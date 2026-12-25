"""Use synthetic telemetry only, including gaps and irregular callback timing."""
from pathlib import Path
from tempfile import TemporaryDirectory
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'tools'))
from turn_replay import Sample, forecasts, samples


points = [Sample(ms, 20, ms / 20, ms / 100, 4)
          for ms in (0, 200, 400, 600, 800, 1000, 1400)]
with TemporaryDirectory() as folder:
    log = Path(folder) / 'events.log'
    csv = Path(folder) / 'drive.csv'
    log.write_text('0 DZ1 replay fix t=0\n' + ''.join(
        f'9 DZ1 replay motion t={p.ms} kmh=20 steer_deg={p.steer} yaw_dps={p.yaw} lever=4 seqNo=1\n'
        for p in points))
    csv.write_text('# example\nt_ms,real_spd_kmh,steer_deg,yaw_dps,lever\n' + ''.join(
        f'{p.ms},20,{p.steer},{p.yaw},4\n' for p in points))
    assert list(samples(log)) == list(samples(csv)) == points

# Two horizons end in the last interval. Interpolate the first at 1200 ms.
first, second = forecasts(points)
assert first[1] == 7 and second[1] == 9
changed = points[:-1] + [points[-1]._replace(yaw=-25)]
other = next(forecasts(changed))
assert first[2] == other[2] and first[1] != other[1]
for bad in (None, points[3]._replace(lever=2), points[3]._replace(kmh=0),
            points[3]._replace(steer=float('nan')), points[3]._replace(yaw=float('inf')),
            points[3]._replace(ms=300)):
    assert not list(forecasts(points[:3] + [bad] + points[4:]))
assert not list(forecasts(points[:-1] + [points[-1]._replace(ms=1401)]))
print('PASS motion logs, CSV, interpolation, independent forecast, reverse and signal loss')
