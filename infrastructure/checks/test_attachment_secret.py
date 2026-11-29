"""Check that first deployment preserves the generated attachment credential."""
import concurrent.futures
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'seaweedfs/init-secret.sh'


class AttachmentSecretTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory = Path(directory.name)
        self.secret = self.directory / 'S3_SECRET_KEY'

    def initialize(self):
        return subprocess.run(['sh', str(SCRIPT)], capture_output=True,
                              env={**os.environ, 'ATTACHMENT_SECRET_DIR': str(self.directory)})

    def test_concurrent_and_later_runs_keep_one_private_secret(self):
        with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
            results = list(pool.map(lambda _: self.initialize(), range(4)))
        self.assertTrue(all(result.returncode == 0 for result in results))
        initial = self.secret.read_text()
        self.assertRegex(initial, r'^[a-f0-9]{64}$')
        self.assertEqual(self.initialize().returncode, 0)
        self.assertEqual(self.secret.read_text(), initial)
        self.assertEqual(self.secret.stat().st_mode & 0o777, 0o600)
        self.assertEqual(self.directory.stat().st_mode & 0o777, 0o700)

    def test_invalid_stored_secret_is_not_replaced(self):
        self.secret.write_text('invalid')
        self.assertNotEqual(self.initialize().returncode, 0)
        self.assertEqual(self.secret.read_text(), 'invalid')
