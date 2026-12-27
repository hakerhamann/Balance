"""Проверка привязки без VPS и реальных данных."""
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import devices


class DeviceTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        root = patch.object(devices, "ROOT", Path(folder.name))
        root.start()
        self.addCleanup(root.stop)
        self.phone = 'a' * 64
        self.code = devices.login('wife', self.phone)[1]['pairing']

    def test_expiry(self):
        with patch.object(devices.time, 'time', return_value=devices.time.time() + 601):
            self.assertEqual('expired', devices.control('approve', 'wife', self.code))

    def test_transfer(self):
        self.assertEqual('expired', devices.control('approve', 'husband', self.code))
        self.assertEqual('approved', devices.control('approve', 'wife', self.code))
        self.assertEqual(403, devices.login('wife', 'b' * 64)[0])
        self.assertEqual(403, devices.login('husband', self.phone)[0])
        with devices.connect() as db:
            db.execute("insert into sessions values ('example',?,9999999999)", (devices.digest(self.phone),))
        devices.control('release', 'wife')
        self.assertEqual('expired', devices.control('approve', 'wife', self.code))
        with devices.connect() as db:
            self.assertFalse(db.execute("select 1 from sessions").fetchone())
        code = devices.login('wife', 'b' * 64)[1]['pairing']
        self.assertEqual('approved', devices.control('approve', 'wife', code))
        self.assertEqual(403, devices.login('wife', self.phone)[0])

    def test_changed_role(self):
        devices.login('husband', self.phone)
        self.assertEqual('expired', devices.control('approve', 'wife', self.code))


if __name__ == '__main__':
    unittest.main()
