#!/usr/bin/env python3
"""Produce an external OpenCV reference fixture from an explicitly authorized image.
Run in a separate evaluation environment with opencv-python==4.10.0.84 and numpy==1.26.4.
Outputs biometric data: keep the image and JSON outside Git, restrict access and retention.
"""
import argparse
import hashlib
import json
from pathlib import Path
import cv2
import numpy as np

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('image', type=Path)
parser.add_argument('--models', required=True, type=Path)
parser.add_argument('--authorized', required=True, action='store_true')
args = parser.parse_args()
if cv2.__version__ != '4.10.0':
    parser.error('requires OpenCV 4.10.0 reference implementation')
for name, digest in (
    ('face-detection.onnx', '8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4'),
    ('face-embedding.onnx', '0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79')):
    if hashlib.sha256((args.models / name).read_bytes()).hexdigest() != digest:
        parser.error('model digest mismatch: ' + name)
image = cv2.imread(str(args.image))
if image is None:
    parser.error('cannot decode image')
height, width = image.shape[:2]
scale = min(640 / width, 640 / height)
resized = cv2.resize(image, (max(1, int(width * scale + .5)), max(1, int(height * scale + .5))))
canvas = np.zeros((640, 640, 3), dtype=np.uint8)
canvas[:resized.shape[0], :resized.shape[1]] = resized
detector = cv2.FaceDetectorYN_create(str(args.models / 'face-detection.onnx'), '', (640, 640), .6, .3, 5000)
_, faces = detector.detect(canvas)
if faces is None or len(faces) != 1:
    parser.error('requires exactly one reference face')
face = faces[0].copy()
face[:14] /= scale
recognizer = cv2.FaceRecognizerSF_create(str(args.models / 'face-embedding.onnx'), '')
aligned = recognizer.alignCrop(image, face.reshape(1, -1))
embedding = recognizer.feature(aligned).flatten()
embedding /= np.linalg.norm(embedding)
print(json.dumps(dict(reference='opencv-4.10.0', image=str(args.image.resolve()),
    imageSha256=hashlib.sha256(args.image.read_bytes()).hexdigest(),
    box=face[:4].tolist(), landmarks=face[4:14].reshape(5, 2).tolist(), embedding=embedding.tolist()), allow_nan=False))
