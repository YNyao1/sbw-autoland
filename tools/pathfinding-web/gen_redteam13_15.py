# -*- coding: utf-8 -*-
"""Generate the three red-team airports 13-15 in AirportConfig.Airport JSON schema."""
import json, math, os

Y = 1.0
HOLD_ALT = Y + 59.0


def seg(x1, z1, x2, z2):
    # Round to 8 decimals so a T-junction endpoint equals the graph's rounded intersection point
    # (otherwise a ~1e-9 near-duplicate severs the host segment's node chain).
    return [round(x1 + 0.5, 8), round(z1 + 0.5, 8), round(x2 + 0.5, 8), round(z2 + 0.5, 8)]


def unit(dx, dz):
    n = math.hypot(dx, dz)
    return dx / n, dz / n


def runway(rid, sx, sz, dx, dz, L, heavy=True, bidir=False, turn=1):
    dx, dz = unit(dx, dz)
    ex, ez = sx + dx * L, sz + dz * L
    tdx, tdz = sx + dx * (L - 20.0), sz + dz * (L - 20.0)
    yaw_land = math.degrees(math.atan2(dx, -dz))
    yaw_takeoff = math.degrees(math.atan2(-dx, dz))
    axis_ew = abs(dz) < 1e-9
    axis_ns = abs(dx) < 1e-9
    if axis_ew:
        minX, maxX = sx - 15.0, ex + 15.0
        minZ, maxZ = sz - 12.0, sz + 12.0
    elif axis_ns:
        minX, maxX = sx - 12.0, sx + 12.0
        minZ, maxZ = sz - 15.0, ez + 15.0
    else:
        xs = [sx, ex, tdx]
        zs = [sz, ez, tdz]
        minX, maxX = min(xs) - 22.0, max(xs) + 22.0
        minZ, maxZ = min(zs) - 22.0, max(zs) + 22.0
    return {
        "id": rid, "heavyAllowed": heavy, "bidirectionalTakeoff": bidir,
        "touchdownX": round(tdx + 0.5, 4), "touchdownY": Y, "touchdownZ": round(tdz + 0.5, 4),
        "headingYaw": round(yaw_land, 4), "runwayLength": L,
        "holdAltitude": HOLD_ALT, "straightLength": 380.0, "patternWidth": 220.0,
        "turnSide": turn,
        "takeoffStartX": round(sx + 0.5, 4), "takeoffStartZ": round(sz + 0.5, 4),
        "takeoffYaw": round(yaw_takeoff, 4),
        "minX": round(minX, 4), "maxX": round(maxX, 4),
        "minZ": round(minZ, 4), "maxZ": round(maxZ, 4),
    }


def hangar(hid, px, pz, ex, ez, exit_yaw, pref=None, size="standard"):
    return {
        "id": hid, "parkX": px + 0.5, "parkZ": pz + 0.5,
        "entryX": ex + 0.5, "entryZ": ez + 0.5,
        "size": size, "preferredRunway": pref, "exitYaw": float(exit_yaw),
    }


def airport(name, primary, runways, hangars, segs):
    return {
        "name": name, "type": "runway",
        "touchdownX": primary["touchdownX"], "touchdownY": primary["touchdownY"],
        "touchdownZ": primary["touchdownZ"], "headingYaw": primary["headingYaw"],
        "runwayLength": primary["runwayLength"], "holdAltitude": primary["holdAltitude"],
        "straightLength": 380.0, "patternWidth": 220.0, "turnSide": primary["turnSide"],
        "takeoffStartX": primary["takeoffStartX"], "takeoffStartZ": primary["takeoffStartZ"],
        "takeoffYaw": primary["takeoffYaw"],
        "runways": runways, "hangars": hangars,
        "customTaxiwaySegments": [seg(*s) for s in segs],
    }


# =========================================================================
# 13. CONVERGING — 三跑道 22° 扇形，延长线（起飞端外 740 m / 起点外 1120 m）同一点收口
# =========================================================================
def build_converging():
    ox, oz = 0.0, 0.0
    Px, Pz = ox + 1000.0, oz
    R0, L = 1120.0, 380.0
    a = math.radians(22.0)
    c, s = math.cos(a), math.sin(a)

    # center + two side runways, all taking off toward P
    C = dict(S=(ox - 120.0, oz), d=(1.0, 0.0), n=(0.0, 1.0))
    # orientation: side whose start is north (z<0) heads south-east: d=(c,+s)
    N = dict(S=(Px - R0 * c, Pz - R0 * s), d=(c, s), n=(-s, c))

    rwC = runway("RW-C", ox - 120.0, oz, 1.0, 0.0, L, heavy=True, bidir=True, turn=1)
    rwN = runway("RW-N", N["S"][0], N["S"][1], N["d"][0], N["d"][1], L, heavy=True, bidir=True, turn=1)
    # south side: start at z>0, head north-east: d=(c,-s); inward normal = (-s,-c)
    Sd = (c, -s)
    Sn = (-s, -c)
    Sst = (Px - R0 * c, Pz + R0 * s)
    rwS = runway("RW-S", Sst[0], Sst[1], Sd[0], Sd[1], L, heavy=True, bidir=True, turn=1)

    def end_of(S_, d_):
        return (S_[0] + d_[0] * L, S_[1] + d_[1] * L)

    EC = (ox - 120.0 + L, oz)
    EN = end_of(N["S"], N["d"])
    ES = end_of(Sst, Sd)
    nC = (0.0, 1.0)
    nN = (-s, c)
    nS = Sn

    def add(P_, v, k):
        return (P_[0] + v[0] * k, P_[1] + v[1] * k)

    OFF = 42.0
    segs = []
    # outer frame: west backbone x=-200, east lane x=380, north/south closure z=+-450
    segs.append((-200, -450, -200, 450))
    segs.append((380, -450, 380, 450))
    segs.append((-200, -450, 380, -450))
    segs.append((-200, 450, 380, 450))

    for (Sx, d, n, E) in [
        (C["S"], C["d"], nC, EC),
        (N["S"], N["d"], nN, EN),
        (Sst, Sd, nS, ES),
    ]:
        A = add(Sx, n, OFF)
        B = add(E, n, OFF)
        # parallel taxiway
        segs.append((A[0], A[1], B[0], B[1]))
        # connectors crossing the centerline at the two thresholds (extend 14m past to force a clean split)
        before = add(Sx, n, -14.0)
        segs.append((before[0], before[1], A[0], A[1]))
        antes = add(E, n, -14.0)
        segs.append((antes[0], antes[1], B[0], B[1]))
        # spurs that tie the parallel lane into the west backbone / east lane
        segs.append((-200, A[1], A[0], A[1]))
        segs.append((B[0], B[1], 380, B[1]))

    stands = []
    # west backbone: 12 stands, facing east into x=-200
    north_z = [-380, -330, -280, -230, -180, -130]
    south_z = [130, 180, 230, 280, 330, 380]
    for i, z in enumerate(north_z):
        role = "HEAVY" if i == 0 else ("MAYDAY_DAMAGED" if i == 2 else "LIGHT")
        stands.append(hangar("CN-%02d" % (i + 1), -242, z, -200, z, -90,
                             "RW-C" if role == "HEAVY" else None,
                             "heavy" if role == "HEAVY" else "standard"))
    for i, z in enumerate(south_z):
        role = "HEAVY" if i == 0 else ("MAYDAY_LOW_FUEL" if i == 3 else "LIGHT")
        stands.append(hangar("CS-%02d" % (i + 1), -242, z, -200, z, -90,
                             "RW-S" if role == "HEAVY" else None,
                             "heavy" if role == "HEAVY" else "standard"))
    # east lane: 4 stands facing west into x=380
    for i, z in enumerate([-180, -120, 120, 180]):
        stands.append(hangar("CE-%02d" % (i + 1), 422, z, 380, z, 90, None, "standard"))

    ap = airport("红队场13·伪交叉空中收口(三跑道22°扇形+延长线740m同点交汇+0s分离)",
                 rwC, [rwC, rwN, rwS], stands, segs)
    return ap


# =========================================================================
# 14. PENDULUM — 单脊回库逆流
# =========================================================================
def build_pendulum():
    rwN = runway("RW-N", 0.0, -250.0, 1.0, 0.0, 380.0, heavy=True, bidir=False, turn=-1)
    rwS = runway("RW-S", 0.0, 0.0, 1.0, 0.0, 340.0, heavy=True, bidir=False, turn=1)
    segs = []
    # the ONLY spine tying both runways to the apron: x = 0, from RW-N threshold down to apron
    segs.append((0, -250, 0, 150))
    # RW-S 45-deg RET at x=180 (landing rolls east->west), lane back to spine
    segs.append((180, 0, 140, 35))
    segs.append((140, 35, 0, 35))
    # RW-N 45-deg RET at x=180, lane back to spine
    segs.append((180, -250, 140, -215))
    segs.append((140, -215, 0, -215))
    # apron lane (dead end, 12 light stands)
    segs.append((0, 150, 340, 150))
    # inner heavy lane (dead end, 4 heavy stands)
    segs.append((0, -110, 160, -110))

    stands = []
    for i in range(12):
        x = 24 + i * 28
        role = "MAYDAY_DAMAGED" if i == 10 else ("MAYDAY_LOW_FUEL" if i == 9 else "LIGHT")
        stands.append(hangar("PA-%02d" % (i + 1), x, 184, x, 150, 180, None, "standard"))
    for i in range(4):
        x = [30, 66, 102, 138][i]
        stands.append(hangar("PH-%02d" % (i + 1), x, -144, x, -110, 0, None, "heavy"))

    ap = airport("红队场14·单脊回库逆流(单一脊梁+落地脱离未入SIPP+出库/回库同线对冲)",
                 rwS, [rwN, rwS], stands, segs)
    return ap


# =========================================================================
# 15. PIT — 深井优先级倒挂 (PBS 局部交换缺口)
# =========================================================================
def build_pit():
    rwA = runway("RW-A", 0.0, -80.0, 1.0, 0.0, 340.0, heavy=True, bidir=False, turn=1)
    rwB = runway("RW-B", 0.0, -210.0, 1.0, 0.0, 380.0, heavy=True, bidir=False, turn=-1)
    segs = []
    # spine x=0 from RW-B threshold to mouth (0,0), crossing RW-A at (0,-80)
    segs.append((0, -210, 0, 0))
    # west loop -> makes (0,0) a 3-way junction (corridor mouth) + parallel bypass to RW-A
    segs.append((0, 0, -70, 0))
    segs.append((-70, 0, -70, -80))
    segs.append((-70, -80, 0, -80))
    # trunk (single lane, 8 light stands)
    segs.append((0, 0, 320, 0))
    # well (perpendicular dead-end, 5 light + 1 heavy)
    segs.append((320, 0, 320, 260))
    # two leaf stubs at the very bottom, each hiding a MAYDAY
    segs.append((320, 260, 430, 260))
    segs.append((320, 260, 210, 260))
    # parallel taxiway RW-A (south side z=-120)
    segs.append((0, -120, 340, -120))
    segs.append((340, -80, 340, -120))
    # parallel taxiway RW-B (north side z=-250)
    segs.append((0, -210, 0, -250))
    segs.append((0, -250, 440, -250))
    segs.append((380, -210, 380, -250))
    # east link between the two parallel taxiways (outside both runway AABBs)
    segs.append((440, -250, 440, -120))
    segs.append((340, -120, 440, -120))

    stands = []
    for i in range(8):
        x = 40 + i * 30
        stands.append(hangar("PT-%02d" % (i + 1), x, -34, x, 0, 0, None, "standard"))
    for i, z in enumerate([40, 80, 120, 160, 200]):
        stands.append(hangar("PW-%02d" % (i + 1), 354, z, 320, z, 90, None, "standard"))
    stands.append(hangar("PH-01", 358, 240, 320, 240, 90, "RW-B", "heavy"))
    stands.append(hangar("PM-01", 394, 294, 394, 260, 180, None, "standard"))
    stands.append(hangar("PM-02", 250, 294, 250, 260, 180, None, "standard"))

    ap = airport("红队场15·深井优先级倒挂(14层深度串井+MAYDAY埋井底+外层轻机堵门)",
                 rwA, [rwA, rwB], stands, segs)
    return ap


if __name__ == "__main__":
    out = [build_converging(), build_pendulum(), build_pit()]
    dst = os.path.join(os.path.dirname(os.path.abspath(__file__)), "redteam_airports_13-15.json")
    with open(dst, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    print("wrote", dst, os.path.getsize(dst), "bytes")
    for a in out:
        print(a["name"], "| runways", len(a["runways"]), "| stands", len(a["hangars"]),
              "| segs", len(a["customTaxiwaySegments"]))

