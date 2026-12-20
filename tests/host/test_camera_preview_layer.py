# SPDX-License-Identifier: GPL-3.0-or-later

"""The guest camera's preview path stays the one upstream fixed (ad74de5).

A synchronous VideoToolbox transfer waits on the same GPU the capture graph is using, so the
preview copy is converted on the CPU with vImage, and frames that are far behind are skipped so
the viewfinder catches up. Both were lost once; this pins them, and pins the file into the
binary the APK ships.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LAYER = ROOT / "guest/camera/preview-layer.m"
BUILD = ROOT / "scripts/build-camera.sh"


class CameraPreviewLayerTest(unittest.TestCase):
    def setUp(self):
        self.source = LAYER.read_text(encoding="utf-8")

    def test_the_preview_copy_is_converted_on_the_cpu(self):
        self.assertIn("vImageConvert_420Yp8_CbCr8ToARGB8888", self.source)
        self.assertIn("kvImage420Yp8_CbCr8", self.source)

    def test_the_matrix_of_the_frame_is_followed(self):
        self.assertIn("kCVImageBufferYCbCrMatrix_ITU_R_709_2", self.source)
        self.assertIn("kCVImageBufferYCbCrMatrix_ITU_R_601_4", self.source)
        self.assertIn("kCVPixelFormatType_420YpCbCr8BiPlanarFullRange", self.source)

    def test_the_gpu_transfer_stays_as_the_fallback(self):
        body = self.source[self.source.index("copyPreview"):]
        self.assertIn("VTPixelTransferSessionTransferImage", body)
        # It is tried only when the CPU conversion did not happen.
        self.assertRegex(body, r"if \(!converted[^)]*VTPixelTransferSession")

    def test_a_preview_far_behind_is_skipped_to_catch_up(self):
        body = self.source[self.source.index("shouldSkipPreview"):]
        self.assertIn("_lastPreview", body)
        late = re.search(r"now - pts > ([\d.]+)", body)
        self.assertIsNotNone(late, "the late threshold is gone")
        self.assertEqual(float(late.group(1)), 0.100)
        gap = re.search(r"now - _lastPreview < ([\d.]+)", body)
        self.assertIsNotNone(gap, "the minimum gap between previews is gone")
        self.assertEqual(float(gap.group(1)), 0.060)

    def test_the_binary_the_apk_ships_is_built_from_it(self):
        build = BUILD.read_text(encoding="utf-8")
        self.assertIn("guest/camera/preview-layer.m", build)


if __name__ == "__main__":
    unittest.main()
