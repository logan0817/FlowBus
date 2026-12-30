"""核验正反两轮独立 JMH 报告，按每个 fork 的实际发送量折算工作线程 CPU 成本。"""
import argparse
import json
import math
from pathlib import Path
from statistics import median

from summarize import ROOT, WORK, validate_identity


PATHS = ('baseline-steady', 'candidate-steady', 'candidate-bound')


def measure(row, scenario):
    settings = ('jmhVersion', 'mode', 'threads', 'forks', 'warmupIterations', 'measurementIterations',
                'warmupTime', 'measurementTime', 'warmupBatchSize', 'measurementBatchSize')
    if (row['benchmark'] != 'com.logan.flowbus.benchmark.EmitPathBenchmark.batch'
            or row['params'] != {'adapter': 'bus', 'scenario': scenario}
            or tuple(row[k] for k in settings) != ('1.37', 'thrpt', 1, 3, 5, 5, '1 s', '1 s', 1, 1)):
        raise ValueError(f'Unexpected emit workload or settings for {scenario}')

    def samples(metric, unit):
        rows = metric['rawData']
        if (metric['scoreUnit'] != unit or len(rows) != 3 or any(len(fork) != 5 for fork in rows)
                or any(not math.isfinite(n) or n <= 0 for fork in rows for n in fork)):
            raise ValueError(f'Invalid {unit} samples')
        return rows

    primary = row['primaryMetric']
    samples(primary, 'ops/ms')
    if not math.isfinite(primary['score']) or primary['score'] <= 0 or not math.isfinite(primary['scoreError']):
        raise ValueError('Invalid throughput or error')
    aux = row['secondaryMetrics']
    sent = samples(aux['sent'], '#')
    if sent != samples(aux['received'], '#') or any(n % 128 for fork in sent for n in fork):
        raise ValueError('Incomplete emit batches')
    cpu = samples(aux['workerCpuNanos'], '#')
    allocated = samples(aux['gc.alloc.rate.norm'], 'B/op')
    # 每个独立 JVM 内按真实投递量加权，避免把同一 JVM 的五轮当成独立进程。
    costs = [sum(times) / sum(counts) for times, counts in zip(cpu, sent)]
    return (primary['score'], primary['scoreError'], costs, median(median(f) for f in allocated) / 128,
            int(sum(map(sum, sent))))


def report(directory, repository):
    version, = [line.split('=', 1)[1].strip() for line in (ROOT / 'gradle.properties').read_text().splitlines()
                if line.startswith('VERSION_NAME=')]
    jar = repository / f'io/github/logan0817/flowbus-core/{version}/flowbus-core-{version}.jar'
    hashes, environments, lines = set(), set(), []
    for direction, paths in [('forward', PATHS), ('reverse', reversed(PATHS))]:
        for path in paths:
            target, scenario = path.split('-')
            file = directory / f'{path}-{direction}.json'
            identity = validate_identity(file, target, version, jar)
            if identity['reportSha256'] in hashes:
                raise ValueError(f'Duplicate measurement {file.name}')
            hashes.add(identity['reportSha256'])
            row, = json.loads(file.read_bytes())
            environments.add((row['jvm'], row['jdkVersion'], row['vmName'], row['vmVersion'], tuple(row['jvmArgs'])))
            score, error, costs, allocated, total = measure(row, scenario)
            lines.append(f'{file.stem}  {score:.3f} ± {error:.3f} 批/ms  CPU {median(costs):.2f} ns/条 '
                         f'[{min(costs):.2f}, {max(costs):.2f}]  {allocated:.2f} B/条  收发各 {total} 条')
    if len(environments) != 1:
        raise ValueError('Different JVM environments')
    return lines


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reports', type=Path, default=WORK / 'build/reports')
    parser.add_argument('--repository', type=Path, default=ROOT / 'build/candidate-maven')
    args = parser.parse_args()
    print(*report(args.reports, args.repository), sep='\n')
