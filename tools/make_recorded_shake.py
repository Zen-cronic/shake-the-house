#!/usr/bin/env python3
"""Write the stored shake the app replays: a list of timed floor positions.

The motion is made up from a few sine waves under a smooth start and stop. It is not a record of
any real earthquake. It is sized to be strong shaking that is hard to stay standing in:
peak floor acceleration near 0.6 g and peak floor speed near 1 m/s.

Usage: python3 tools/make_recorded_shake.py > app/src/main/assets/recorded_shake.csv
"""
import math

DURATION_S = 7.0
RATE_HZ = 60
RAMP_UP_S = 1.0
RAMP_DOWN_S = 1.4


def envelope(t: float) -> float:
    if t < RAMP_UP_S:
        return 0.5 - 0.5 * math.cos(math.pi * t / RAMP_UP_S)
    if t > DURATION_S - RAMP_DOWN_S:
        return 0.5 + 0.5 * math.cos(math.pi * (t - (DURATION_S - RAMP_DOWN_S)) / RAMP_DOWN_S)
    return 1.0


def position(t: float) -> tuple[float, float, float]:
    e = envelope(t)
    x = e * (0.16 * math.sin(2 * math.pi * 0.85 * t) + 0.012 * math.sin(2 * math.pi * 2.1 * t + 0.6))
    z = e * (0.11 * math.sin(2 * math.pi * 0.70 * t + 1.1) + 0.008 * math.sin(2 * math.pi * 1.7 * t))
    return x, 0.0, z


def main() -> None:
    start = position(0.0)
    print("# Stored shake: floor position in metres, made from sine waves, not a real earthquake record.")
    print("time_ms,x_m,y_m,z_m")
    for i in range(int(DURATION_S * RATE_HZ) + 1):
        t = i / RATE_HZ
        x, y, z = position(t)
        print(f"{t * 1000:.3f},{x - start[0]:.5f},{y:.5f},{z - start[2]:.5f}")


if __name__ == "__main__":
    main()
