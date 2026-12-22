"""Arithmetic/CLI tests with synthetic score fixtures, never biometric accuracy evidence."""
import importlib.util
import subprocess
import sys
import unittest
import uuid
from pathlib import Path

SCRIPT = Path(__file__).with_name('face-calibration.py')
spec = importlib.util.spec_from_file_location('face_calibration', SCRIPT)
calibration = importlib.util.module_from_spec(spec)
spec.loader.exec_module(calibration)


class CalibrationToolTest(unittest.TestCase):
    def test_threshold_equality_and_denominators(self):
        rows = [{'label': label, 'score': score} for label, score in (
            ('genuine', .6), ('genuine', .4), ('impostor', .6), ('impostor', .3))]
        result = calibration.evaluate(rows, .6)
        self.assertEqual(result['falseAccepts'], 1)
        self.assertEqual(result['falseRejects'], 1)
        self.assertEqual(result['FAR'], .5)
        self.assertEqual(result['FRR'], .5)

    def test_empty_cohort_has_unknown_rates(self):
        result = calibration.evaluate([], .6)
        self.assertIsNone(result['FAR'])
        self.assertIsNone(result['FRR'])

    def test_cli_rejects_nonfinite_and_wrong_model_scores(self):
        directory = SCRIPT.resolve().parents[1] / 'target'
        directory.mkdir(exist_ok=True)
        source = directory / ('synthetic-calibration-' + uuid.uuid4().hex + '.csv')
        try:
            for score, model in (('nan', calibration.MODEL), ('.5', 'wrong-model')):
                source.write_text('label,score,model_version,camera,lighting,quality,tablet\n'
                                  f'genuine,{score},{model},test,test,test,test\n', encoding='utf-8')
                result = subprocess.run([sys.executable, str(SCRIPT), str(source), '--threshold', '.6'],
                                        capture_output=True, text=True)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(result.stdout, '')
        finally:
            source.unlink(missing_ok=True)


if __name__ == '__main__':
    unittest.main()
