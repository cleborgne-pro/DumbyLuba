"""Non-printed mock-ups of the robot and of the station with its garage roof (approximate, TO MEASURE)."""
from __future__ import annotations

from geometry import *  # noqa: F403 (primitives shared by every part)
from params import *  # noqa: F403 (parameters shared by every part)


def make_robot() -> dict[str, M]:
    parts: dict[str, M] = {}
    wheels = []
    for x in (-215.0, 215.0):
        for y in (-214.0, 214.0):
            wheels.append(cyl_y(120, y - 42, y + 42, x, 120))
    parts["wheels"] = union(*wheels)
    chassis = ext(rr(600, 340, 40), 60, 200).translate((0, 0, 0))
    parts["chassis"] = chassis
    shell = M.batch_hull([
        ext(rr(640, 380, 60), 185, 222).translate((-10, 0, 0)),
        ext(rr(600, 350, 60), DECK_Z - 0.01, DECK_Z).translate((-20, 0, 0)),
        ext(rr(60, 300, 20), 120, 200).translate((310, 0, 0)),
    ])
    parts["shell"] = shell
    parts["bumper"] = box(338, 358, -200, 200, 95, 150)
    cam = M.batch_hull([
        box(CAM_X0, CAM_X0 + 65, -45, 45, DECK_Z - 5, DECK_Z + 6),
        box(CAM_X0 + 7, CAM_X0 + 57, -40, 40, CAM_TOP - 7, CAM_TOP),
    ])
    parts["camera"] = cam
    parts["camera_lens"] = cyl_x(9, CAM_X0 + 55, CAM_X0 + 66, 0, CAM_TOP - 15, 32)
    parts["rain_sensor"] = box(238, 262, 62, 86, DECK_Z - 1, DECK_Z + 2.5)
    parts["buttons"] = box(-260, -170, -55, 55, DECK_Z - 1, DECK_Z + 2)
    parts["stop_button"] = cyl(20, DECK_Z, DECK_Z + 12, -215, 30)
    return parts


def make_station() -> dict[str, M]:
    parts: dict[str, M] = {}
    parts["plate"] = box(-430, -60, -260, 260, 0, 12)
    parts["tower"] = box(-475, -405, -110, 110, 0, ROOF_Z + 20)
    roof = M.batch_hull([
        box(-480, 345, -340, 340, ROOF_Z, ROOF_Z + 40),
        box(-470, 300, -320, 320, ROOF_Z + 85, ROOF_Z + 95),
    ])
    parts["roof"] = roof
    return parts
