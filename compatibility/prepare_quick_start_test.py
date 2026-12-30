import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import prepare_quick_start as guide


class QuickStartTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        (self.root / 'docs/en').mkdir(parents=True)
        self.pages = [self.root / 'docs' / lang / 'quick-start-2.0.md' for lang in ('', 'en')]
        self.text = (guide.ROOT / 'docs/quick-start-2.0.md').read_text(encoding='utf-8')
        (self.root / 'gradle.properties').write_bytes((guide.ROOT / 'gradle.properties').read_bytes())
        settings = patch.multiple(guide, ROOT=self.root, OUT=self.root / 'out')
        settings.start()
        self.addCleanup(settings.stop)

    def test_translated_code_drift(self):
        self.pages[0].write_text(self.text, encoding='utf-8')
        self.pages[1].write_text(self.text.replace('import ', '// import ', 1), encoding='utf-8')
        with self.assertRaisesRegex(ValueError, '不一致'):
            guide.main()

    def test_both_guides_pointing_at_stale_artifacts(self):
        for page in self.pages:
            page.write_text(self.text.replace('flowbus-core:', 'flowbus-core:stale-'), encoding='utf-8')
        with self.assertRaisesRegex(ValueError, '当前版本'):
            guide.main()
