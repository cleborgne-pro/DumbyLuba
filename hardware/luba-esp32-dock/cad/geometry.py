"""Geometry primitives on manifold3d: solids, cross-sections, cables, strips and mesh conversion."""
from __future__ import annotations

import math
from typing import TYPE_CHECKING

import manifold3d as mf
import numpy as np

if TYPE_CHECKING:
    import trimesh

M = mf.Manifold
CS = mf.CrossSection
SEG = 64


def rr(x: float, y: float, r: float) -> CS:
    """Centered rounded rectangle."""
    r = min(r, x / 2 - 0.01, y / 2 - 0.01)
    return CS.square((x - 2 * r, y - 2 * r), True).offset(r, mf.JoinType.Round, 2.0, SEG)


def ext(cs: CS, z0: float, z1: float) -> M:
    return M.extrude(cs, z1 - z0).translate((0, 0, z0))


def box(x0, x1, y0, y1, z0, z1) -> M:
    return M.cube((x1 - x0, y1 - y0, z1 - z0)).translate((x0, y0, z0))


def cyl(r: float, z0: float, z1: float, x=0.0, y=0.0, seg=SEG) -> M:
    return M.cylinder(z1 - z0, r, r, seg).translate((x, y, z0))


def hexprism(flats: float, z0: float, z1: float, x=0.0, y=0.0) -> M:
    rc = flats / math.sqrt(3)
    return M.cylinder(z1 - z0, rc, rc, 6).translate((x, y, z0))


def cyl_x(r, x0, x1, y, z, seg=SEG) -> M:
    return M.cylinder(x1 - x0, r, r, seg).rotate((0, 90, 0)).translate((x0, y, z))


def cyl_y(r, y0, y1, x, z, seg=SEG) -> M:
    return M.cylinder(y1 - y0, r, r, seg).rotate((-90, 0, 0)).translate((x, y0, z))


def profile_xz(points, width_y: float) -> M:
    """(x, z) profile extruded over width y, centered in y."""
    return M.extrude(CS([points]), width_y).rotate((90, 0, 0)).translate((0, width_y / 2, 0))


def union(*parts: M) -> M:
    return M.batch_boolean(list(parts), mf.OpType.Add)


def check(m: M, name: str) -> M:
    if m.status() != mf.Error.NoError or m.is_empty():
        raise SystemExit(f"Invalid geometry: {name} ({m.status()})")
    return m


def tube(points, r: float, seg: int = 16) -> M:
    """Cable along a polyline (capsules)."""
    balls = [M.sphere(r, seg).translate(p) for p in points]
    return union(*[M.batch_hull([a, b]) for a, b in zip(balls, balls[1:])])


def path_length(points) -> float:
    return sum(math.dist(a, b) for a, b in zip(points, points[1:]))


def prism_xz(points, y0: float, y1: float) -> M:
    """(x, z) profile extruded from y0 to y1 (any winding)."""
    area = sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(points, points[1:] + points[:1]))
    return profile_xz(points if area > 0 else points[::-1], y1 - y0).translate((0, (y0 + y1) / 2, 0))


def prism_yz(points, x0: float, x1: float) -> M:
    """(y, z) profile extruded from x0 to x1 (any winding)."""
    area = sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(points, points[1:] + points[:1]))
    # extrusion along z, then (x, y, z) → (z, x, y): the profile lands in the yz plane, the length on x
    return M.extrude(CS([points if area > 0 else points[::-1]]), x1 - x0).rotate((90, 0, 90)).translate((x0, 0, 0))


def glyph(sign: str, x: float, y: float, size: float = 5.0, stroke: float = 0.8) -> CS:
    """Engraved + or − (in the xy plane)."""
    bar = CS.square((size, stroke), True)
    g = bar if sign == "-" else bar + CS.square((stroke, size), True)
    return g.translate((x, y))


def strip(points, y: float, w: float, t: float) -> M:
    """Thin strip of width w (y) and thickness t along a polyline in the xz plane."""
    cubes = [M.cube((t, w, t), True).translate((x, y, z)) for x, z in points]
    return union(*[M.batch_hull([a, b]) for a, b in zip(cubes, cubes[1:])])


def to_trimesh(m: M) -> trimesh.Trimesh:
    # imported here: building and checking the parts needs no trimesh, only the outputs of generate.py do
    import trimesh

    mesh = m.to_mesh()
    return trimesh.Trimesh(np.asarray(mesh.vert_properties)[:, :3], np.asarray(mesh.tri_verts), process=False)
