package com.binhlaig.pos.face.service;

import java.awt.image.BufferedImage;
import java.util.List;

public interface FaceDetectionService {
    /** Must reject zero/multiple faces and inadequate quality; never select the largest face. */
    Detection detectExactlyOne(BufferedImage image);

    record Point(double x, double y) {}
    record Quality(boolean acceptable, List<String> reasons) {
        public Quality { reasons = List.copyOf(reasons); }
    }
    record Detection(int x, int y, int width, int height, List<Point> landmarks, Quality quality) {
        public Detection { landmarks = List.copyOf(landmarks); }
    }
}
