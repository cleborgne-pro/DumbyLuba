"""Coupling of the two coils versus distance and offset, and the current the receiver can then deliver.

Estimate, not a measurement: each coil is reduced to one loop at its mean radius and the mutual
inductance comes from the Neumann integral. An offset coil pair at distance d is worth an aligned
pair at the distance d_eq that gives the same mutual inductance; the current is then read in the
vendor's distance table (log interpolation). The bench test of the README decides.
"""
from __future__ import annotations

import math
from functools import lru_cache

import numpy as np

from params import COIL_ID, COIL_OD, COIL_TABLE, RX_COIL_OD

MU0 = 4e-7 * math.pi
TX_R = (COIL_ID + COIL_OD) / 4                    # mean radius of the windings, mm
RX_R = (COIL_ID + RX_COIL_OD) / 4
STEPS = 240                                       # points per loop: well below 1 % error at these distances


@lru_cache(maxsize=None)
def mutual(d: float, rho: float) -> float:
    """Mutual inductance (nH) of the two mean loops, parallel, at axial distance d and lateral offset rho (mm)."""
    t = np.linspace(0.0, 2 * np.pi, STEPS, endpoint=False)
    c, s = np.cos(t), np.sin(t)
    p1 = np.stack([TX_R * c, TX_R * s, np.zeros_like(t)], 1)
    p2 = np.stack([rho + RX_R * c, RX_R * s, np.full_like(t, d)], 1)
    dl1 = np.stack([-TX_R * s, TX_R * c], 1) * (2 * np.pi / STEPS)
    dl2 = np.stack([-RX_R * s, RX_R * c], 1) * (2 * np.pi / STEPS)
    r = np.linalg.norm(p1[:, None, :] - p2[None, :, :], axis=2)
    return float(MU0 / (4 * np.pi) * np.sum((dl1 @ dl2.T) / r) * 1e6)      # mm → m and H → nH


def table_current(d: float) -> float:
    """Vendor output current (A at 5 V) for aligned coils at distance d (mm); 0 beyond the table."""
    ds, amps = zip(*COIL_TABLE)
    if d <= ds[0]:
        return amps[0]
    if d >= ds[-1]:
        return 0.0
    return float(math.exp(np.interp(d, ds, np.log(amps))))


@lru_cache(maxsize=1)
def aligned_mutuals() -> tuple[np.ndarray, np.ndarray]:
    """Mutual inductance of the aligned loops from 2 to 120 mm (0.25 mm steps), decreasing with the distance."""
    ds = np.arange(2.0, 120.0, 0.25)
    return ds, np.array([mutual(float(d), 0.0) for d in ds])


def equivalent_distance(d: float, rho: float) -> float:
    """Aligned distance with the same mutual inductance as distance d and offset rho."""
    ds, ms = aligned_mutuals()
    return float(np.interp(-mutual(d, rho), -ms, ds))


def current(d: float, rho: float) -> float:
    """Estimated output current (A) at coil distance d and lateral offset rho (mm)."""
    return table_current(equivalent_distance(d, rho))


def max_distance(rho: float, need: float, d_from: float) -> float:
    """Largest distance from d_from up at which the current still reaches need with offset rho (0.1 mm steps)."""
    d = d_from
    while current(round(d + 0.1, 1), rho) >= need and d < 60:
        d = round(d + 0.1, 1)
    return d


def max_offset(d: float, need: float) -> float:
    """Largest lateral offset at distance d at which the current still reaches need (0.5 mm steps)."""
    rho = 0.0
    while current(d, rho + 0.5) >= need and rho < 80:
        rho += 0.5
    return rho
