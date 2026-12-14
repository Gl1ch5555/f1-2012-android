"""Read one or more independent SurfaceFlinger --latency logs (one layer per file)."""
import argparse
import json
import math
from pathlib import Path
from statistics import fmean

PENDING = 2**63 - 1

def summarize(log, target_fps):
    # AOSP FrameTracker: desiredPresentTime, actualPresentTime, frameReadyTime.
    # SurfaceFlinger returns a rolling window. Remove duplicates, including
    # overlap between adjacent snapshots. Flag gaps rather than hiding tails.
    times, window, last = set(), set(), set()
    discontinuities = 0
    for row in [*log.splitlines(), '0']:
        fields = row.split()
        if len(fields) == 1 and fields[0].isdigit():
            if window:
                if last and last.isdisjoint(window):
                    discontinuities += 1
                times.update(window)
                last, window = window, set()
        elif len(fields) == 3:
            try:
                _, present, _ = map(int, fields)
            except ValueError:
                continue
            if 0 < present < PENDING:
                window.add(present)
    ordered = sorted(times)
    ms = sorted((b-a)/1e6 for a,b in zip(ordered,ordered[1:]))
    if not ms:
        raise ValueError('No valid frame intervals for this layer')
    n = len(ms)
    tail = ms[-math.ceil(n/100):]
    def percentile(q):
        return round(ms[math.ceil(q*n/100)-1],3)
    warnings = []
    if n < 100:
        warnings.append('Fewer than 100 intervals: p99 and 1% low are unstable')
    if discontinuities:
        warnings.append('Disjoint snapshots: missing frames possible, repeat with faster polling')
    return dict(intervals=n, seconds=round(sum(ms)/1000,3), target_fps=target_fps,
                fps=round(1000/fmean(ms),2), low_1pct_fps=round(1000/fmean(tail),2),
                p50_ms=percentile(50), p95_ms=percentile(95), p99_ms=percentile(99),
                worst_ms=percentile(100), over_1_5_budget=sum(t>1500/target_fps for t in ms),
                over_50ms=sum(t>50 for t in ms), over_100ms=sum(t>100 for t in ms),
                warnings=warnings)

def test():
    # Two overlapping dumps with duplicate, zero and unsignalled rows.
    ns = [1_000_000_000 + 10_000_000*i for i in range(100)] + [2_110_000_000]
    def dump(rows):
        return ('10000000\n0 0 0\n0 %d 0\n' % PENDING +
                ''.join(f'0 {n} 0\n' for n in rows))
    r = summarize(dump(ns[:72])+dump(ns[50:]),60)
    assert (r['intervals'],r['p99_ms'],r['worst_ms'],r['low_1pct_fps']) == (100,10,120,8.33)
    assert r['over_1_5_budget']==r['over_50ms']==r['over_100ms']==1 and not r['warnings']
    assert len(summarize(dump(ns[:5])+dump(ns[8:10]),60)['warnings'])==2
    try:
        summarize(dump([]),60)
    except ValueError:
        print('PASS synthetic timing parser (no device data)')
        return
    raise AssertionError('Empty capture accepted')

if __name__=='__main__':
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument('logs',type=Path,nargs='*')
    ap.add_argument('--target',type=int,default=60)
    ap.add_argument('--self-test',action='store_true')
    a=ap.parse_args()
    if a.target<=0 or not (a.logs or a.self_test):
        ap.error('Expected a positive target and log(s) or --self-test')
    if a.self_test:
        test()
    for file in a.logs:
        try:
            print(json.dumps({'source':str(file),**summarize(file.read_text(),a.target)}))
        except (OSError,ValueError) as e:
            ap.error(f'{file}: {e}')
