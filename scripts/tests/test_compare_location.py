"""Run the public CSV command on synthetic, anonymous observations."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


TOOL = Path(__file__).with_name('compare_location.py')
HEADER = 'device,sdk,mode,api,scenario,point,first_ms,stale,after_stop,outside\n'


class CompareLocationTest(unittest.TestCase):
    def run_csv(self, data, header=HEADER):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / 'sample.csv'
            path.write_text(header + data, encoding='utf-8-sig')
            return subprocess.run([sys.executable, '-X', 'utf8', str(TOOL), str(path)],
                                  capture_output=True, encoding='utf-8')

    def table(self, data, header=HEADER):
        result = self.run_csv(data, header)
        self.assertEqual(0, result.returncode, result.stderr)
        return [row.split('\t') for row in result.stdout.splitlines()[1:]]

    def test_windows_are_inclusive_and_each_metric_has_its_own_denominator(self):
        mock, root = self.table(
            'A,Android35,mock,GPS,换点,1,5000,0,0,\n'
            'A,Android35,mock,GPS,换点,2,5001,1,,\n'
            'A,Android35,mock,GPS,换点,3,15000,0,,\n'
            'A,Android35,mock,GPS,换点,4,15001,0,,\n'
            'A,Android35,mock,GPS,换点,5,timeout,,1,\n'
            'A,Android35,mock,GPS,换点,6,,,,\n'
            'A,Android35,root,GPS,换点,1,0,0,,1\n')
        self.assertEqual(mock[4:], ['mock', '6', '1', '1/5', '3/5', '1/5', '1/4', '1/2', '未测'])
        self.assertEqual(root[4:], ['root', '1', '1', '1/1', '1/1', '0/1', '0/1', '未测', '1/1'])

    def test_device_sdk_api_and_scenario_are_never_merged(self):
        rows = self.table(
            'A,HMS1,mock,GPS,sleep,1,120\n'
            'B,HMS1,root,GPS,sleep,1,120\n'
            'A,HMS2,root,GPS,sleep,1,120\n'
            'A,HMS1,root,fused,sleep,1,120\n'
            'A,HMS1,root,GPS,wake,1,120\n',
            'device,sdk,mode,api,scenario,point,first_ms\n')
        self.assertEqual(len(rows), 10)
        self.assertTrue(all(row[6] == '0' for row in rows))
        self.assertEqual(sum(row[7:] == ['未测'] * 6 for row in rows), 5)

    def test_empty_file_with_header_reports_untested(self):
        self.assertEqual(self.table(''), [['未测']])

    def test_rejects_duplicates_invalid_values_and_unexpected_columns_without_echoing_rows(self):
        prefix = 'A,Android35,mock,GPS,foreground,1,'
        row = prefix + '20,0,0,0\n'
        for data in (row + row, prefix + '-1,0,0,0', prefix + '20,0,2,0',
                     prefix + '20,0,0,0,private', prefix + 'private,0,0,0'):
            with self.subTest(data=data):
                result = self.run_csv(data)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(result.stdout, '')
                self.assertNotIn('private', result.stderr)
        self.assertNotEqual(self.run_csv(row, HEADER.strip() + ',lat,lon\n').returncode, 0)
