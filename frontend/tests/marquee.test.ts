import assert from 'node:assert/strict';
import test from 'node:test';
import { computeMarqueeMetrics } from '../src/composables/marquee.ts';

test('computeMarqueeMetrics stays idle when text fits and clamps scroll duration when overflowing', () => {
  assert.deepEqual(computeMarqueeMetrics(120, 140), { overflow: false, distancePx: 0, durationSec: 0 });
  assert.deepEqual(computeMarqueeMetrics(141, 140), { overflow: false, distancePx: 0, durationSec: 0 });
  assert.deepEqual(computeMarqueeMetrics(0, 0), { overflow: false, distancePx: 0, durationSec: 0 });

  const short = computeMarqueeMetrics(180, 140);
  assert.equal(short.overflow, true);
  assert.equal(short.distancePx, 40);
  assert.equal(short.durationSec, 4.5);

  const long = computeMarqueeMetrics(1200, 200);
  assert.equal(long.overflow, true);
  assert.equal(long.distancePx, 1000);
  assert.equal(long.durationSec, 14);
});
