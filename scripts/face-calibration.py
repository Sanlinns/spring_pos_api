#!/usr/bin/env python3
"""Evaluate a selected threshold against authorized, held-out production-adapter scores.
No threshold selection, approval ID generation, image processing, or authentication bypass.
"""
import argparse
import csv
import json
import math
from collections import defaultdict
from pathlib import Path

MODEL = 'sface-2021dec:0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79:java-align-v1'


def evaluate(rows, threshold):
    genuine = [r['score'] for r in rows if r['label'] == 'genuine']
    impostor = [r['score'] for r in rows if r['label'] == 'impostor']
    fa = sum(s >= threshold for s in impostor)
    fr = sum(s < threshold for s in genuine)
    return dict(genuineCount=len(genuine), impostorCount=len(impostor),
                falseAccepts=fa, falseRejects=fr,
                FAR=fa / len(impostor) if impostor else None,
                FRR=fr / len(genuine) if genuine else None,
                genuineScores=sorted(genuine), impostorScores=sorted(impostor))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('scores', type=Path)
    parser.add_argument('--threshold', required=True, type=float)
    args = parser.parse_args()
    if not math.isfinite(args.threshold) or not 0 < args.threshold < 1:
        parser.error('threshold must be finite and in (0,1), matching server policy')
    with args.scores.open(newline='', encoding='utf-8') as stream:
        reader = csv.DictReader(stream)
        required = {'label', 'score', 'model_version', 'camera', 'lighting', 'quality', 'tablet'}
        if not required.issubset(reader.fieldnames or []):
            parser.error('CSV columns required: ' + ','.join(sorted(required)))
        rows = list(reader)
    if not rows:
        parser.error('evaluation data is empty')
    for row in rows:
        try:
            row['score'] = float(row['score'])
        except (ValueError, TypeError):
            parser.error('invalid numeric score')
        if (row['label'] not in ('genuine', 'impostor') or row['model_version'] != MODEL
                or not math.isfinite(row['score']) or not -1 <= row['score'] <= 1
                or any(not (row[k] or '').strip() for k in ('camera', 'lighting', 'quality', 'tablet'))):
            parser.error('invalid score, label, cohort or model version')
    if {r['label'] for r in rows} != {'genuine', 'impostor'}:
        parser.error('both genuine and impostor samples are required')
    report = dict(modelVersion=MODEL, threshold=args.threshold, approvalGranted=False,
                  overall=evaluate(rows, args.threshold), cohorts={})
    for dimension in ('camera', 'lighting', 'quality', 'tablet'):
        groups = defaultdict(list)
        for row in rows:
            groups[row[dimension]].append(row)
        report['cohorts'][dimension] = {name: evaluate(group, args.threshold) for name, group in groups.items()}
    print(json.dumps(report, indent=2, allow_nan=False))


if __name__ == '__main__':
    main()
