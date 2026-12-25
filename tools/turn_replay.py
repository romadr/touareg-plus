"""Compare one-second heading forecasts offline. Input is a single trip per file.

The reference is the integral of subsequent measured yaw, not GPS ground truth.
The in-car coefficients were fitted on an earlier, separate drive.
Only aggregate errors leave this script. No car services or network are used.
"""
import argparse
import csv
import math
from pathlib import Path
from statistics import mean
from typing import NamedTuple


class Sample(NamedTuple):
    ms: int
    kmh: float
    steer: float
    yaw: float
    lever: int


def records(stream, legacy):
    if legacy:
        yield from csv.DictReader(line for line in stream if not line.startswith('#'))
    else:
        for line in stream:
            _, marker, tail = line.partition(' DZ1 replay motion ')
            if marker:
                yield dict(pair.split('=', 1) for pair in tail.split() if '=' in pair)


def samples(path):
    legacy = path.suffix.lower() == '.csv'
    with path.open(encoding='utf-8') as stream:
        last = None
        for row in records(stream, legacy):
            try:
                point = Sample(int(row['t_ms' if legacy else 't']),
                               float(row['real_spd_kmh' if legacy else 'kmh']),
                               float(row['steer_deg']), float(row['yaw_dps']), int(row['lever']))
            except (TypeError, KeyError, ValueError):
                last = None
                yield None
                continue
            # Match the recorder's 5 Hz cap when importing earlier CSVs.
            if last is not None and 0 <= point.ms - last < 200:
                continue
            last = point.ms
            yield point


def predict(previous, now):
    rate = (now.steer - previous.steer) * 1000 / (now.ms - previous.ms)
    # Degrees, degrees/s and km/h. The sign follows the vehicle yaw sensor.
    return .530 * now.yaw + now.kmh * (.547 * now.steer + .297 * rate) / 200


def forecasts(points):
    """Only the current and previous sample are available at prediction time."""
    history = []
    for point in points:
        if (point is None or not 4 <= point.lever <= 13 or not 2 <= point.kmh <= 300
                or not abs(point.steer) <= 1080 or not abs(point.yaw) <= 360):
            history.clear()
            continue
        if history and not 200 <= point.ms - history[-1].ms <= 400:
            history.clear()
        history.append(point)
        while len(history) >= 3 and point.ms >= history[1].ms + 1000:
            previous = history.pop(0)
            now = history[0]
            if not 5 <= now.kmh <= 50:
                continue
            rotation = (now.steer - previous.steer) * 1000 / (now.ms - previous.ms)
            predicted = predict(previous, now)
            if (abs(rotation) > 800 or abs(now.yaw) > 50 or abs(predicted) > 50
                    or (now.steer * now.yaw < 0 and abs(now.steer) > 30 and abs(now.yaw) > 5)):
                continue
            actual = 0
            for a, b in zip(history, history[1:]):
                dt = min(b.ms, now.ms + 1000) - a.ms
                end_yaw = a.yaw + (b.yaw - a.yaw) * dt / (b.ms - a.ms)
                actual += (a.yaw + end_yaw) * dt / 2000
            yield now, actual, predicted


def report(rows):
    if not rows:
        return 'no continuous forward samples'
    def errors(values):
        ordered = sorted(values)
        return f'{mean(ordered):.2f}/{ordered[math.ceil(.95 * len(ordered)) - 1]:.2f}'
    yaw = errors(abs(now.yaw - actual) for now, actual, _ in rows)
    combined = errors(abs(predicted - actual) for _, actual, predicted in rows)
    return f'windows={len(rows)} yaw={yaw} yaw+steering={combined}'


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('trips', nargs='+', type=Path)
    args = parser.parse_args()
    rows = [row for path in args.trips for row in forecasts(samples(path))]
    print('One-second yaw change, mean/p95 absolute error in degrees')
    print('All', report(rows))
    print('Turns', report([row for row in rows if abs(row[0].steer) >= 30 or abs(row[0].yaw) >= 5]))
