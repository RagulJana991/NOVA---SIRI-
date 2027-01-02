import unittest
from unittest.mock import patch
import arm_compare as arm

ROW = "100,90,5,395,365000,440000,-1"
LINE = "v1|arm0|0|0|" + ";".join([ROW] * 5)


class MatrixTest(unittest.TestCase):
    def test_missing_telemetry_is_not_zero(self):
        data = arm.parse(LINE, "arm0", 5)
        self.assertIsNone(data["trials"][0]["swap_kib"])
        self.assertIsNone(arm.summary(data)["p95_ms"])

    def test_nearest_rank(self):
        line = "v1|arm1|0|1|" + ";".join(ROW.replace("100,", f"{i},") for i in range(101, 131))
        stats = arm.summary(arm.parse(line, "arm1", 30))
        self.assertEqual(stats["p95_ms"], 129)
        self.assertEqual(stats["median_ms"], 115.5)

    def test_reject_incomplete_wrong_variant_and_bad_timing(self):
        for line in [LINE.replace("arm0", "arm2"), LINE.split(";")[0],
                     LINE.replace(",90,", ",0,"), LINE.replace("395", "nan"), LINE + ",junk"]:
            with self.subTest(line=line), self.assertRaises(ValueError):
                arm.parse(line, "arm0", 5)

    def test_common_cpu_flags(self):
        info = "Features : fphp asimdhp atomics crc32 asimddp"
        arm.preflight("arm0", "")
        arm.preflight("arm2", info)
        arm.preflight("arm3", info + " i8mm")
        with self.assertRaises(ValueError):
            arm.preflight("arm3", info + " i8mm\n" + info)

    @patch("builtins.input", return_value="")
    @patch("arm_compare.adb")
    def test_collect_only_new_result(self, adb, _):
        old = "1.00 " + LINE
        adb.side_effect = ["11", "1", "Success", "ok", "23", "USER\nu11_a418", old,
                           "23", "11", old + "\n2.00 " + LINE]
        result = arm.measure("arm0", "a.apk", "11", 5)
        self.assertEqual(len(result["trials"]), 5)

    @patch("builtins.input", return_value="")
    @patch("arm_compare.adb")
    def test_stale_measurement_rejected(self, adb, _):
        adb.side_effect = ["0", "1", "Success", "ok", "1", "u0_a20", LINE, "1", "0", LINE]
        with self.assertRaises(ValueError):
            arm.measure("arm0", "a.apk", "0", 5)


if __name__ == "__main__":
    unittest.main()
