import copy
import unittest
from emit_report import measure


def sample(value, unit='#'):
    return {'scoreUnit': unit, 'rawData': [[value] * 5 for _ in range(3)]}


class EmitReportTest(unittest.TestCase):
    def setUp(self):
        self.row = dict(benchmark='com.logan.flowbus.benchmark.EmitPathBenchmark.batch',
                        params=dict(adapter='bus', scenario='steady'), jmhVersion='1.37', mode='thrpt',
                        threads=1, forks=3, warmupIterations=5, measurementIterations=5,
                        warmupTime='1 s', measurementTime='1 s', warmupBatchSize=1, measurementBatchSize=1,
                        primaryMetric=dict(sample(10, 'ops/ms'), score=10, scoreError=0.1),
                        secondaryMetrics={'sent': sample(128), 'received': sample(128),
                                          'workerCpuNanos': sample(1280), 'gc.alloc.rate.norm': sample(256, 'B/op')})

    def test_cpu_uses_total_events_within_each_fork(self):
        for metric in ('sent', 'received'):
            self.row['secondaryMetrics'][metric]['rawData'][0][0] = 768
        self.assertEqual((10, 0.1, [5, 10, 10], 2, 2560), measure(self.row, 'steady'))

    def test_invalid_fork_or_lost_events_cannot_generate_a_comparison(self):
        for key, value in [('sent', 0), ('received', 256), ('workerCpuNanos', float('nan')),
                           ('workerCpuNanos', -1), ('gc.alloc.rate.norm', float('inf'))]:
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                row = copy.deepcopy(self.row)
                row['secondaryMetrics'][key]['rawData'][2][4] = value
                measure(row, 'steady')
        with self.assertRaises(ValueError):
            measure(self.row, 'bound')
        self.row['secondaryMetrics']['workerCpuNanos']['rawData'][0].pop()
        with self.assertRaises(ValueError):
            measure(self.row, 'steady')
