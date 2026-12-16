"""Synthetic checks for the offline CEF report. No Windows session required."""
from pathlib import Path
import runpy
import unittest


metrics = runpy.run_path(str(Path(__file__).with_name("desktop-resources.py")))


class PaintMetricsTest(unittest.TestCase):
    def setUp(self):
        self.trial = {"times": {"playing": 1000, "trayIdle": 20000}, "paint": []}

    def frame(self, time):
        # CSV values are strings. A skipped presentation copies pixels without uploading.
        return dict(timeMs=str(time), copied=str(15 * 2**20), boundsBytes=str(3 * 2**20),
                    uploaded="0", copyNs="7500000", submitNs="0")

    def test_fixed_window_and_byte_weighting(self):
        self.trial["paint"] = [self.frame(t) for t in (2999, 3000, 10499, 10500)]
        self.trial["paint"][2].update(copied=str(30 * 2**20), uploaded=str(30 * 2**20),
                                      submitNs="15000000")
        self.assertEqual(metrics["paint_summary"](self.trial, "playing"),
                         dict(frames=2, fps=0.27, boundsPercent=13.33, copyMiBps=6,
                              uploadMiBps=4, copyMsPerSecond=2, submitMsPerSecond=2))

    def test_partial_uses_original_area(self):
        self.trial["paintMode"] = "partial"
        full = dict(self.frame(3000), outside="1")
        region = dict(full, outside="0", frameBytes=full["copied"], copied=full["boundsBytes"], uploaded=full["boundsBytes"])
        self.trial["paint"] = [full, region]
        result = metrics["paint_summary"](self.trial, "playing")
        self.assertEqual(result["boundsPercent"], 20)
        self.assertEqual(result["partialFrames"], 1)
        self.assertEqual(result["outsideFrames"], 1)
        self.assertEqual(result["copyMiBps"], 2.4)
        self.assertEqual(result["uploadMiBps"], 0.4)
        region["outside"] = "1"
        with self.assertRaises(ValueError):
            metrics["paint_summary"](self.trial, "playing")
        region["outside"] = "0"
        region["frameBytes"] = "1"
        with self.assertRaises(ValueError):
            metrics["paint_summary"](self.trial, "playing")

    def test_hidden_view_may_stop_painting(self):
        result = metrics["paint_summary"](self.trial, "trayIdle")
        self.assertEqual(result["frames"], 0)
        self.assertIsNone(result["boundsPercent"])
        with self.assertRaises(ValueError):
            metrics["paint_summary"](self.trial, "playing")

    def test_invalid_area_or_negative_timing(self):
        for invalid in ({"boundsBytes": "0"}, {"copied": "1"}, {"submitNs": "-1"}):
            self.trial["paint"] = [{**self.frame(3000), **invalid}]
            with self.assertRaises(ValueError):
                metrics["paint_summary"](self.trial, "playing")


if __name__ == "__main__":
    unittest.main()
