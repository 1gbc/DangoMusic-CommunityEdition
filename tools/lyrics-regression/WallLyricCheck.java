import dangomusicce.lyrics.*;
import dangomusicce.platform.WallCell;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Offline unit tests for the 3rd lyric style ("Wall lyrics"):
 * ray scanning, cardinal wall and floor orientation, ceiling placement, 75% solidity tolerance,
 * distance-adaptive sizing, wrapping, overlap avoidance, spillover, and trail retention.
 */
public final class WallLyricCheck {

    private static final class GridWorld implements WallCellQuery, WallClearQuery {
        private final Map<Long, WallCell> cells = new HashMap<>();

        private static long key(int x, int y, int z) {
            return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | ((long) y & 0xFFFL);
        }

        void set(int x, int y, int z, WallCell cell) {
            cells.put(key(x, y, z), cell);
        }

        void fill(int x0, int x1, int y0, int y1, int z0, int z1, WallCell cell) {
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) {
                    for (int z = z0; z <= z1; z++) {
                        set(x, y, z, cell);
                    }
                }
            }
        }

        @Override
        public WallCell cell(int x, int y, int z) {
            return cells.getOrDefault(key(x, y, z), WallCell.OPEN);
        }

        @Override
        public double clearFraction(double x0, double y0, double z0, double x1, double y1, double z1) {
            int steps = 24;
            for (int i = 1; i < steps; i++) {
                double t = i / (double) steps;
                int x = (int) Math.floor(x0 + (x1 - x0) * t);
                int y = (int) Math.floor(y0 + (y1 - y0) * t);
                int z = (int) Math.floor(z0 + (z1 - z0) * t);
                WallCell material = cell(x, y, z);
                if (material != WallCell.OPEN && material != WallCell.WATER) return t;
            }
            return 1.0;
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static WallProbe probe(double ex, double ey, double ez, double vx, double vy, double vz,
                                   double mvx, double mvy, double mvz, double maxDist, float scale) {
        return new WallProbe(
            new WallVec3(ex, ey, ez),
            new WallVec3(vx, vy, vz),
            new WallVec3(mvx, mvy, mvz),
            70.0,
            720,
            maxDist,
            scale
        );
    }

    private static boolean separated(WallBounds a, WallBounds b) {
        return a.getMaxV() + 0.2 <= b.getMinV() || b.getMaxV() + 0.2 <= a.getMinV()
            || a.getMaxU() + 0.2 <= b.getMinU() || b.getMaxU() + 0.2 <= a.getMinU();
    }

    private static WallBounds floorWestBoundsXZ(WallPlacement placement) {
        WallBounds bounds = placement.getBounds();
        return new WallBounds(bounds.getMinV(), bounds.getMaxV(), bounds.getMinU(), bounds.getMaxU());
    }

    private static int visibleNorthCorners(WallPlacement placement, WallVec3 eye, WallClearQuery clear) {
        WallBounds bounds = placement.getBounds();
        double z = placement.getCenter().getZ();
        int visible = 0;
        for (double u : new double[] {bounds.getMinU(), bounds.getMaxU()}) {
            for (double v : new double[] {bounds.getMinV(), bounds.getMaxV()}) {
                // A north-facing wall has world x = -u and world y = v.
                if (clear.clearFraction(eye.getX(), eye.getY(), eye.getZ(), -u, v, z) >= 0.96) visible++;
            }
        }
        return visible;
    }

    private static WallPlacement foldPlacement(WallFace face, int plane, WallVec3 anchor, WallBounds bounds) {
        return new WallPlacement(face, plane, anchor, anchor, bounds, 1f, List.of("Fold"), null, null,
            false, 1L, null, 0L, face.getYawDeg(), face.getPitchDeg(), null, false, false, false, false);
    }

    public static void main(String[] args) {
        WallLineMeasure measure = text -> text.length() * 6f;

        // 1. All 4 cardinal wall faces & negative coordinates
        for (WallFace face : WallFace.values()) {
            if (face.getNy() != 0) continue;
            GridWorld w = new GridWorld();
            int px = -12, py = 60, pz = -20;
            if (face.getNz() != 0) w.fill(px - 3, px + 3, py, py + 3, pz, pz, WallCell.BACKING);
            else w.fill(px, px, py, py + 3, pz - 3, pz + 3, WallCell.BACKING);

            double ex = px + 0.5 + face.getNx() * 6.0;
            double ey = py + 2.0;
            double ez = pz + 0.5 + face.getNz() * 6.0;
            WallProbe p = probe(ex, ey, ez, -face.getNx(), 0, -face.getNz(), 0, 0, 0, 24.0, 1.0f);
            List<WallCandidate> cands = WallLyricPlacer.INSTANCE.findCandidates(p, w);
            check(!cands.isEmpty() && cands.get(0).getFace() == face, "Must detect wall face " + face);

            WallPlacement placed = WallLyricPlacer.INSTANCE.place(
                p, new WallTextContent("Hello Night City", null, "你好夜之城"), measure, w, w, List.of(), 1L, 0L
            );
            check(placed != null && placed.getFace() == face, "Must place lyric on " + face);
            check(placed.getYawDeg() == face.getYawDeg() && placed.getPitchDeg() == 0f,
                "Wall must keep its render orientation on " + face);
            check(WallLyricPlacer.INSTANCE.isSupported(placed, w), "Placed lyric must be supported on " + face);
        }

        // 2. Minimum 3x2 size rejection (2x2 wall fails)
        {
            GridWorld w = new GridWorld();
            w.fill(0, 1, 64, 65, 10, 10, WallCell.BACKING);
            WallProbe p = probe(1.0, 65.0, 4.0, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
            check(WallLyricPlacer.INSTANCE.findCandidates(p, w).isEmpty(), "2x2 wall should be rejected");
        }

        // 3. 75% solidity tolerance for full walls (4x2 with 6/8 valid passes; 5/8 fails)
        {
            GridWorld w6 = new GridWorld();
            w6.fill(0, 3, 64, 65, 10, 10, WallCell.BACKING);
            w6.set(0, 64, 10, WallCell.OPEN);
            w6.set(3, 65, 10, WallCell.BLOCKED);
            WallProbe p = probe(2.0, 65.0, 4.0, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
            check(WallLyricPlacer.INSTANCE.findCandidates(p, w6).stream().anyMatch(c -> !c.getLowLedge()
                    && c.getValidCells() == 6), "4x2 with 6/8 (75%) valid should pass as a full wall");

            GridWorld w5 = new GridWorld();
            w5.fill(0, 3, 64, 65, 10, 10, WallCell.BACKING);
            w5.set(0, 64, 10, WallCell.OPEN);
            w5.set(2, 64, 10, WallCell.BLOCKED);
            w5.set(3, 65, 10, WallCell.BLOCKED);
            check(WallLyricPlacer.INSTANCE.findCandidates(p, w5).stream().noneMatch(c -> !c.getLowLedge()),
                "4x2 with 5/8 (<75%) and no 75% 3x2 subwall should fail as a full wall");
        }

        // 4. Distance limit & unloaded cell filtering
        {
            GridWorld w = new GridWorld();
            w.fill(0, 7, 64, 68, 30, 30, WallCell.BACKING);
            WallProbe nearLimit = probe(4.0, 66.0, 0.0, 0, 0, 1, 0, 0, 0, 20.0, 1.0f);
            check(WallLyricPlacer.INSTANCE.findCandidates(nearLimit, w).isEmpty(), "Wall beyond maxDistance must not match");

            w.set(0, 64, 30, WallCell.UNLOADED);
            WallProbe wideLimit = probe(4.0, 66.0, 0.0, 0, 0, 1, 0, 0, 0, 40.0, 1.0f);
            WallPlacement placed = WallLyricPlacer.INSTANCE.place(
                wideLimit, new WallTextContent("Test", null, null), measure, w, w, List.of(), 1L, 0L
            );
            check(placed != null && placed.getScale() > 0f, "Valid area beside 1 unloaded corner still places if footprint avoids UNLOADED");
        }

        // 5. Same-wall overlap avoidance, wrapping, budget retention, exit animation, and idle gaps
        {
            GridWorld w = new GridWorld();
            w.fill(-5, 6, 62, 67, 10, 10, WallCell.BACKING);
            final long[] clock = {1_000_000_000L};
            WallLyricTrail trail = new WallLyricTrail(() -> clock[0]);
            Object worldA = new Object();
            trail.syncWorld(worldA);

            WallProbe p = probe(1.0, 65.0, 2.0, 0, 0, 1, 0.4, 0, 0.2, 24.0, 1.0f);
            WallPlacement p1 = trail.promoteOrPlace(
                "L1", new WallTextContent("And no one understands this rhythm tonight", null, "今晚无人理解这旋律"),
                1000L, p, measure, w, w, 2
            );
            check(p1 != null && p1.getMainRows().size() >= 1 && p1.getMainRows().size() <= 3, "Long line should wrap within 1..3 rows");

            clock[0] += 1_000_000_000L;
            WallPlacement p2 = trail.promoteOrPlace(
                "L2", new WallTextContent("雨の音に消された零時をもう一度", null, null),
                2000L, p, measure, w, w, 2
            );
            check(p2 != null && trail.allVisible().size() == 2, "Budget=2 retains both placements");
            check(separated(p1.getBounds(), p2.getBounds()), "Retained placements on the same wall must not overlap");

            clock[0] += 12_500_000_000L;
            trail.tick(w, 2);
            check(trail.active() == p2 && trail.trails().size() == 1 && trail.exiting().isEmpty()
                    && trail.trails().get(0).getPlacedAtNanos() == p1.getPlacedAtNanos(),
                "Both lines must remain visible after 12.5s within budget");
            check(trail.retireRank(p2) == 0 && trail.retireRank(trail.trails().get(0)) == 1,
                "Current and newest retired lines must have ranks 0 and 1");

            WallTextContent third = new WallTextContent("Line three", null, null);
            WallPlacement p3 = trail.promoteOrPlace("L3", third, 3000L, p, measure, w, w, 2);
            check(p3 != null && trail.active() == p3 && trail.trails().size() == 1
                    && trail.trails().get(0).getPlacedAtNanos() == p2.getPlacedAtNanos(),
                "The third line must retain the second line within budget");
            check(trail.exiting().size() == 1, "The oldest line must enter the exit queue when the budget is exceeded");
            WallPlacement exiting = trail.exiting().get(0);
            check(exiting.getPlacedAtNanos() == p1.getPlacedAtNanos()
                    && Long.valueOf(clock[0]).equals(exiting.getExitingAtNanos())
                    && trail.retireRank(exiting) == -1 && trail.allVisible().contains(exiting),
                "The exiting line must remain visible with an exit timestamp and rank -1");

            clock[0] += 450_000_000L;
            trail.tick(w, 2);
            check(trail.exiting().isEmpty() && trail.allVisible().size() == 2,
                "The evicted line must be gone after 450ms");

            WallProbe gap = probe(1.0, 65.0, 2.0, 0, 0, 1, 0, 0, 0, 0.0, 1.0f);
            long gapStart = clock[0];
            trail.promoteOrPlace("gap", new WallTextContent("", null, null), 3500L, gap, measure, w, w, 2);
            check(trail.active() == null && trail.retiredCount() == 2 && trail.exiting().isEmpty(),
                "Starting a gap must retire the current line and preserve both retained lines");
            check(trail.retireRank(trail.trails().get(1)) == 1 && trail.retireRank(trail.trails().get(0)) == 2,
                "Retired ranks must count from newest to oldest");
            clock[0] = gapStart + 15_900_000_000L;
            trail.tick(w, 2);
            check(trail.trails().size() == 2 && trail.exiting().isEmpty(),
                "An idle gap under 16 seconds must keep both retained lines");
            clock[0] = gapStart + 16_500_000_000L;
            trail.tick(w, 2);
            List<WallPlacement> gapExits = trail.exiting();
            check(trail.trails().isEmpty() && gapExits.size() == 2 && trail.allVisible().size() == 2
                    && gapExits.get(0).getPlacedAtNanos() == p2.getPlacedAtNanos()
                    && gapExits.get(1).getPlacedAtNanos() == p3.getPlacedAtNanos()
                    && gapExits.stream().allMatch(line -> Long.valueOf(clock[0]).equals(line.getExitingAtNanos())),
                "A 16.5-second idle gap must start both retained lines exiting");
            clock[0] += 450_000_000L;
            trail.tick(w, 2);
            check(trail.exiting().isEmpty() && trail.allVisible().isEmpty(),
                "Both idle-gap exits must finish within 450 ms");

            WallPlacement p4 = trail.promoteOrPlace("L4", third, 4000L, p, measure, w, w, 2);
            check(p4 != null, "A lyric after the gap must place cleanly");
            int bx = (int) Math.floor(p4.getCenter().getX());
            int by = (int) Math.floor(p4.getCenter().getY());
            int bz = p4.getPlaneCoord();
            w.fill(bx - 1, bx + 1, by - 1, by + 1, bz, bz, WallCell.OPEN);
            trail.tick(w, 2);
            check(trail.active() == null, "Breaking backing blocks must remove the unsupported active line");

            w.fill(-5, 6, 62, 67, 10, 10, WallCell.BACKING);
            check(trail.promoteOrPlace("L5", third, 5000L, p, measure, w, w, 2) != null,
                "A new line must place after restoring the wall");
            trail.syncWorld(new Object());
            check(trail.allVisible().isEmpty(), "Changing world instance clears trail");
        }

        // 6. 14-degree off-center wall detection (would fall between 0 and 30 deg rays)
        {
            GridWorld w = new GridWorld();
            w.fill(3, 5, 64, 66, 14, 14, WallCell.BACKING);
            WallProbe p = probe(0.5, 65.0, 0.5, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
            List<WallCandidate> cands = WallLyricPlacer.INSTANCE.findCandidates(p, w);
            check(!cands.isEmpty(), "Must detect 3x3 wall at ~14 deg off-center yaw");
            WallPlacement placed = WallLyricPlacer.INSTANCE.place(
                p, new WallTextContent("Side wall", null, null), measure, w, w, List.of(), 1L, 0L
            );
            check(placed != null, "Must place lyric on 14 deg off-center wall");
        }

        // 7. Grazing clearFraction (>= 0.96) tolerance vs real occlusion (0.50)
        {
            GridWorld w = new GridWorld();
            w.fill(-2, 2, 64, 66, 10, 10, WallCell.BACKING);
            WallProbe p = probe(0.5, 65.0, 2.0, 0, 0, 1, 0, 0, 0, 24.0, 0.0f);
            WallClearQuery grazing = (x0, y0, z0, x1, y1, z1) -> 0.97;
            WallPlacement ok = WallLyricPlacer.INSTANCE.place(
                p, new WallTextContent("Grazing ray", null, null), measure, w, grazing, List.of(), 1L, 0L
            );
            check(ok != null, "Grazing clearFraction 0.97 should succeed");

            WallClearQuery occluded = (x0, y0, z0, x1, y1, z1) -> 0.50;
            WallPlacement blocked = WallLyricPlacer.INSTANCE.place(
                p, new WallTextContent("Blocked ray", null, null), measure, w, occluded, List.of(), 1L, 0L
            );
            check(blocked == null, "Occluded clearFraction 0.50 must be rejected");
        }

        // 8. Eye voxel BLOCKED still marches forward, while inside solid wall yields no placement
        {
            GridWorld w = new GridWorld();
            w.set(0, 65, 0, WallCell.BLOCKED);
            w.fill(-2, 2, 64, 66, 10, 10, WallCell.BACKING);
            WallProbe p = probe(0.5, 65.5, 0.5, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
            WallPlacement placed = WallLyricPlacer.INSTANCE.place(
                p, new WallTextContent("Through tall grass", null, null), measure, w, (x0, y0, z0, x1, y1, z1) -> 1.0, List.of(), 1L, 0L
            );
            check(placed != null, "Eye inside BLOCKED cell (e.g. tall grass/doorway) still detects wall ahead");

            GridWorld solid = new GridWorld();
            solid.fill(-2, 2, 64, 66, 0, 2, WallCell.BACKING);
            WallProbe inside = probe(0.5, 65.5, 1.5, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
            WallPlacement trapped = WallLyricPlacer.INSTANCE.place(
                inside, new WallTextContent("Inside wall", null, null), measure, solid, solid, List.of(), 1L, 0L
            );
            check(trapped == null, "Eye surrounded inside solid blocks must not place");
        }

        // 9. Floor placement in all four cardinal view directions
        {
            GridWorld w = new GridWorld();
            w.fill(-34, 0, 63, 63, -38, -4, WallCell.BACKING);
            WallTextContent content = new WallTextContent("Floor lyric", null, null);
            for (WallFace direction : List.of(WallFace.NORTH, WallFace.SOUTH, WallFace.EAST, WallFace.WEST)) {
                WallProbe p = probe(-17.5, 65.5, -21.5, -direction.getNx(), -0.5, -direction.getNz(),
                    0, 0, 0, 24.0, 1.0f);
                List<WallCandidate> candidates = WallLyricPlacer.INSTANCE.findCandidates(p, w);
                check(candidates.stream().anyMatch(c -> c.getFace() == WallFace.UP
                        && c.getYawDeg() == direction.getYawDeg() && c.getPitchDeg() == 90f),
                    "Must detect a floor oriented at yaw " + direction.getYawDeg());
                WallPlacement floor = WallLyricPlacer.INSTANCE.place(p, content, measure, w, w, List.of(), 1L, 0L);
                check(floor != null && floor.getFace() == WallFace.UP && floor.getPitchDeg() == 90f
                        && floor.getYawDeg() == direction.getYawDeg(), "Must place a cardinal floor lyric");
                check(floor.getPlaneCoord() == 63 && floor.getWallAnchor().getY() == 64.0
                        && floor.getCenter().getY() == 64.0 + WallLyricPlacer.SURFACE_OFFSET
                        && WallLyricPlacer.INSTANCE.isSupported(floor, w), "Floor lyric must sit above its backing block");
            }

            WallProbe north = probe(-17.5, 67.0, -21.5, 0, -1, 0.01, 0, 0, 0, 24.0, 1.0f);
            WallProbe west = probe(-17.5, 67.0, -21.5, 0.01, -1, 0, 0, 0, 0, 24.0, 1.0f);
            WallPlacement first = WallLyricPlacer.INSTANCE.place(north, content, measure, w, w, List.of(), 1L, 0L);
            check(first != null && first.getYawDeg() == 0f, "Must place a floor line before changing view yaw");
            WallBounds bounds = first.getBounds();
            WallBounds firstWorldXZ = new WallBounds(-bounds.getMaxU(), -bounds.getMinU(),
                bounds.getMinV(), bounds.getMaxV());
            WallPlacement open = WallLyricPlacer.INSTANCE.place(west, content, measure, w, w, List.of(), 2L, 0L);
            check(open != null && open.getYawDeg() == -90f && !separated(firstWorldXZ, floorWestBoundsXZ(open)),
                "An empty floor would let the rotated line use the same world-space area");
            WallPlacement shifted = WallLyricPlacer.INSTANCE.place(west, content, measure, w, w, List.of(first), 2L, 0L);
            check(shifted != null && shifted.getYawDeg() == -90f && separated(firstWorldXZ, floorWestBoundsXZ(shifted)),
                "Floor placements with different yaws must avoid overlap in world space");
        }

        // 10. Ceiling detection, render orientation, and backing support
        {
            GridWorld w = new GridWorld();
            w.fill(-14, 14, 70, 70, -14, 14, WallCell.BACKING);
            WallProbe p = probe(0.5, 67.5, 0.5, 0, 0.5, 1, 0, 0, 0, 24.0, 1.0f);
            check(WallLyricPlacer.INSTANCE.findCandidates(p, w).stream().anyMatch(c -> c.getFace() == WallFace.DOWN),
                "Looking upward must detect the ceiling");
            WallPlacement ceiling = WallLyricPlacer.INSTANCE.place(p, new WallTextContent("Ceiling lyric", null, null),
                measure, w, w, List.of(), 1L, 0L);
            check(ceiling != null && ceiling.getFace() == WallFace.DOWN && ceiling.getPitchDeg() == -90f
                    && ceiling.getYawDeg() == 0f, "Must place an oriented ceiling lyric");
            check(ceiling.getPlaneCoord() == 70 && ceiling.getWallAnchor().getY() == 70.0
                    && ceiling.getCenter().getY() == 70.0 - WallLyricPlacer.SURFACE_OFFSET
                    && WallLyricPlacer.INSTANCE.isSupported(ceiling, w), "Ceiling lyric must sit below its backing block");
        }

        // 11. A tight wall spills onto the floor before evicting any retained line
        {
            GridWorld w = new GridWorld();
            w.fill(-16, 14, 63, 63, -16, 7, WallCell.BACKING);
            w.fill(-1, 1, 64, 65, 8, 8, WallCell.BACKING);
            final long[] clock = {1_000_000_000L};
            WallLyricTrail trail = new WallLyricTrail(() -> clock[0]);
            WallProbe p = probe(-7.5, 65.05, 1.0, 0.73, -0.5, 0.68, 0, 0, 0, 24.0, 1.0f);
            WallTextContent content = new WallTextContent("AAAAAAAAAAAAAA\nBBBBBBBBBBBBBB\nCCCCCCCCCCCCCC", null, null);
            WallPlacement wall = trail.promoteOrPlace("wall", content, 1000L, p, measure, w, w, 4);
            check(wall != null && wall.getFace() == WallFace.NORTH && wall.getFace().getNy() == 0,
                "The 3x2 wall must take the first line even with a larger floor available");
            clock[0] += 1_000_000_000L;
            WallPlacement floor = trail.promoteOrPlace("floor", content, 2000L, p, measure, w, w, 4);
            check(floor != null && floor.getFace() == WallFace.UP && floor.getPlaneCoord() == 63
                    && trail.allVisible().size() == 2 && trail.exiting().isEmpty()
                    && trail.trails().size() == 1 && trail.trails().get(0).getPlacedAtNanos() == wall.getPlacedAtNanos(),
                "The next line must spill onto the floor and keep the previous wall line");
            check(floor.getYawDeg() == wall.getYawDeg(), "The spillover floor should align with the nearby wall");

            clock[0] += 1_000_000_000L;
            WallClearQuery wallOnly = (x0, y0, z0, x1, y1, z1) ->
                y1 > 64.1 ? w.clearFraction(x0, y0, z0, x1, y1, z1) : 0.0;
            WallPlacement nextWall = trail.promoteOrPlace("next wall", content, 3000L, p, measure, w, wallOnly, 4);
            check(nextWall != null && nextWall.getFace() == WallFace.NORTH && trail.retiredCount() == 1
                    && trail.exiting().size() == 1 && trail.exiting().get(0).getPlacedAtNanos() == wall.getPlacedAtNanos(),
                "Evicting a line to free its surface must queue its exit even when within budget");

            w.fill(-1, 1, 64, 65, 8, 8, WallCell.OPEN);
            trail.tick(w, 4);
            check(trail.active() == null && trail.exiting().isEmpty() && trail.allVisible().size() == 1,
                "Removing the wall must immediately clear both wall lines and preserve the floor line");
        }

        // 12. Late-game GTNH distance and an eight-line retention budget
        {
            GridWorld w = new GridWorld();
            w.fill(-6, 5, 62, 67, 80, 80, WallCell.BACKING);
            WallProbe p = probe(0.0, 65.0, 0.0, 0, 0, 1, 0, 0, 0, 128.0, 2.1f);
            check(WallLyricPlacer.INSTANCE.findCandidates(p, w).stream().anyMatch(c -> c.getValidCells() == 12 * 6),
                "An 80-block scan must find the full 12x6 wall");
            final long[] clock = {1_000_000_000L};
            WallLyricTrail trail = new WallLyricTrail(() -> clock[0]);
            for (int i = 1; i <= 6; i++) {
                WallPlacement far = trail.promoteOrPlace(i, new WallTextContent(Integer.toString(i), null, null),
                    i * 1000L, p, measure, w, w, 8);
                check(far != null && far.getFace() == WallFace.NORTH && far.getPlaneCoord() == 80
                        && far.getScale() * WallLyricPlacer.ROW_HEIGHT > 2.0f,
                    "Line " + i + " must place on the distant wall at the enlarged scale");
                clock[0] += 1_000_000_000L;
            }
            check(trail.allVisible().size() >= 6 && trail.exiting().isEmpty(),
                "Budget 8 must keep at least six distant wall lyrics visible together");
        }

        // 13. Floor lyrics align with a flanking wall while looking along the corridor
        {
            GridWorld w = new GridWorld();
            w.fill(-6, 4, 63, 63, 0, 10, WallCell.BACKING);
            w.fill(5, 5, 64, 67, 0, 10, WallCell.BACKING);
            WallProbe p = probe(0.5, 65.5, 1.5, 0, -0.5, 1, 0, 0, 0, 24.0, 1.0f);
            WallTextContent content = new WallTextContent("Corridor lyric", null, null);
            WallPlacement wall = WallLyricPlacer.INSTANCE.place(p, content, measure, w, w, List.of(), 1L, 0L);
            check(wall != null && wall.getFace() == WallFace.WEST && wall.getPlaneCoord() == 5,
                "The first corridor lyric must place on the west-facing wall");

            WallClearQuery floorOnly = (x0, y0, z0, x1, y1, z1) ->
                y1 < 64.1 ? w.clearFraction(x0, y0, z0, x1, y1, z1) : 0.0;
            WallPlacement floor = WallLyricPlacer.INSTANCE.place(p, content, measure, w, floorOnly, List.of(), 2L, 0L);
            check(floor != null && floor.getFace() == WallFace.UP && floor.getPlaneCoord() == 63
                    && floor.getYawDeg() == WallFace.WEST.getYawDeg(),
                "A floor lyric must align with the detected west-facing wall beside the corridor");
        }

        // 14. The roof edge folds downward onto the north face
        {
            GridWorld w = new GridWorld();
            w.set(0, 64, 0, WallCell.BACKING);
            w.set(0, 64, -1, WallCell.OPEN);
            w.set(0, 65, -1, WallCell.OPEN);
            WallPlacement roof = foldPlacement(WallFace.UP, 64, new WallVec3(0.5, 65.0, 0.5),
                new WallBounds(-0.4, 0.4, -0.8, 0.2));
            check(!WallSurfaceFold.INSTANCE.isFlat(roof, w), "A roof lyric overhanging the edge must require folding");
            FoldedGlyphPose folded = WallSurfaceFold.INSTANCE.resolve(roof, 0.0, -0.8,
                WallLyricPlacer.SURFACE_OFFSET, w);
            check(folded.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                    && folded.getFrame().getVAxis().equals(new WallInt3(0, 1, 0)),
                "Folding off the roof must produce a north-facing upright frame");
        }

        // 15. A protruding block folds first onto its side and then onto its front
        {
            GridWorld w = new GridWorld();
            w.set(0, 64, 5, WallCell.BACKING);
            w.set(-1, 64, 4, WallCell.BACKING);
            WallPlacement wall = foldPlacement(WallFace.NORTH, 5, new WallVec3(0.5, 64.5, 5.0),
                new WallBounds(-0.4, 1.8, -0.4, 0.4));
            check(!WallSurfaceFold.INSTANCE.isFlat(wall, w), "A lyric crossing the inner corner must require folding");
            FoldedGlyphPose side = WallSurfaceFold.INSTANCE.resolve(wall, 0.8, 0.0,
                WallLyricPlacer.SURFACE_OFFSET, w);
            check(side.getFrame().getNormal().equals(new WallInt3(1, 0, 0)),
                "The inner corner must fold onto the east face of the protruding block");
            FoldedGlyphPose front = WallSurfaceFold.INSTANCE.resolve(wall, 1.8, 0.0,
                WallLyricPlacer.SURFACE_OFFSET, w);
            check(front.getFrame().getNormal().equals(new WallInt3(0, 0, -1)),
                "Walking beyond the protruding block's side must fold onto its north face");
        }

        // 16. A narrow pillar fits upright CJK and wrapped upright Latin lyrics
        {
            GridWorld w = new GridWorld();
            w.fill(0, 0, 64, 69, 10, 10, WallCell.BACKING);
            WallProbe p = probe(0.5, 66.5, 4.0, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
            check(WallLyricPlacer.INSTANCE.findCandidates(p, w).stream().anyMatch(c -> c.getFace() == WallFace.NORTH
                    && c.getVertical() && c.getValidCells() == 6), "A 1x6 wall must be detected as a pillar");
            WallPlacement cjk = WallLyricPlacer.INSTANCE.place(p, new WallTextContent("夜空に光る星", null, null),
                measure, w, w, List.of(), 1L, 0L);
            check(cjk != null && cjk.getVertical() && !cjk.getVerticalSideways(),
                "CJK lyrics must fit upright on the pillar");
            WallPlacement latin = WallLyricPlacer.INSTANCE.place(p, new WallTextContent("I can see you everywhere", null, null),
                measure, w, w, List.of(), 1L, 0L);
            check(latin != null && latin.getVertical() && !latin.getVerticalSideways()
                    && latin.getMainRows().size() >= 3, "Latin lyrics must wrap into upright rows on the pillar");
        }

        // 17. A foreground pillar can occlude one corner even when the center ray is clear
        {
            GridWorld w = new GridWorld();
            w.fill(-5, 6, 62, 67, 10, 10, WallCell.BACKING);
            WallProbe p = probe(0.5, 65.0, 2.0, 0, 0, 1, 0, 0, 0, 24.0, 0.0f);
            WallTextContent content = new WallTextContent("Foreground pillar", null, null);
            // The pillar's shadow reaches the negative-U upper corner beyond the clear center strip.
            WallClearQuery pillar = (x0, y0, z0, x1, y1, z1) -> x1 > 1.0 && y1 > 65.0 ? 0.4 : 1.0;
            WallPlacement centered = WallLyricPlacer.INSTANCE.place(p, content, measure, w, w, List.of(), 1L, 0L);
            check(centered != null && centered.getFace() == WallFace.NORTH && centered.getPlaneCoord() == 10,
                "The unobstructed lyric must place on the north wall");
            WallVec3 eye = p.getEye();
            WallVec3 center = centered.getCenter();
            check(pillar.clearFraction(eye.getX(), eye.getY(), eye.getZ(),
                    center.getX(), center.getY(), center.getZ()) == 1.0
                    && visibleNorthCorners(centered, eye, pillar) == 3,
                "The foreground pillar must leave the center clear and block one corner");

            WallPlacement shifted = WallLyricPlacer.INSTANCE.place(p, content, measure, w, pillar, List.of(), 1L, 0L);
            check(shifted != null && shifted.getFace() == WallFace.NORTH && shifted.getPlaneCoord() == 10
                    && visibleNorthCorners(shifted, eye, pillar) == 4,
                "The lyric must shift to a slot with four visible corners");

            // This clear strip is narrower than the corner probes of any readable row.
            WallClearQuery strip = (x0, y0, z0, x1, y1, z1) -> Math.abs(y1 - 65.0) < 0.05 ? 1.0 : 0.4;
            WallPlacement blocked = WallLyricPlacer.INSTANCE.place(p, content, measure, w, strip, List.of(), 1L, 0L);
            check(blocked == null, "The lyric must be rejected when every slot has an occluded corner");
        }

        // 18. A one-block-tall ledge fits a single horizontal row
        {
            GridWorld w = new GridWorld();
            w.fill(0, 3, 64, 64, 10, 10, WallCell.BACKING);
            WallProbe p = probe(2.0, 64.5, 4.0, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
            WallPlacement placed = WallLyricPlacer.INSTANCE.place(p, new WallTextContent("Ledge lyric", null, null),
                measure, w, w, List.of(), 1L, 0L);
            check(placed != null && placed.getMainRows().size() == 1 && !placed.getVertical(),
                "The ledge must fit one horizontal lyric row");
        }

        // 19. A canopy supports lyrics, while a solid wall takes priority
        {
            GridWorld w = new GridWorld();
            w.fill(0, 3, 64, 66, 10, 10, WallCell.FOLIAGE);
            WallProbe p = probe(2.0, 65.5, 4.0, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
            WallTextContent content = new WallTextContent("Canopy lyric", null, null);
            WallPlacement canopy = WallLyricPlacer.INSTANCE.place(p, content, measure, w, w, List.of(), 1L, 0L);
            check(canopy != null && canopy.getFoliage() && WallLyricPlacer.INSTANCE.isSupported(canopy, w),
                "The foliage canopy must support the lyric");

            w.fill(-5, -3, 64, 65, 10, 10, WallCell.BACKING);
            WallPlacement wall = WallLyricPlacer.INSTANCE.place(p, content, measure, w, w, List.of(), 1L, 0L);
            check(wall != null && !wall.getFoliage(), "The solid wall must take priority over the larger canopy");
        }

        // 20. A floor lyric can sit on the submerged riverbed
        {
            GridWorld w = new GridWorld();
            w.fill(-6, 6, 62, 62, 0, 12, WallCell.BACKING);
            w.fill(-6, 6, 63, 63, 0, 12, WallCell.WATER);
            WallProbe p = probe(0.5, 65.5, 1.5, 0, -0.7, 1.0, 0, 0, 0, 24.0, 1.0f);
            WallPlacement placed = WallLyricPlacer.INSTANCE.place(p, new WallTextContent("Riverbed lyric", null, null),
                measure, w, w, List.of(), 1L, 0L);
            check(placed != null && placed.getPlaneCoord() == 62 && placed.getFace() == WallFace.UP
                    && placed.getSubmerged() && WallLyricPlacer.INSTANCE.isSupported(placed, w),
                "The riverbed must support the submerged floor lyric");
        }

        // 21a. A one-block ledge takes priority over the floor
        {
            GridWorld w = new GridWorld();
            w.fill(-6, 6, 63, 63, 0, 14, WallCell.BACKING);
            w.fill(-2, 2, 64, 64, 8, 8, WallCell.BACKING);
            WallProbe p = probe(0.5, 65.5, 2.0, 0, -0.45, 1, 0, 0, 0, 24.0, 1.0f);
            WallPlacement ledge = WallLyricPlacer.INSTANCE.place(p, new WallTextContent("Hillside lyric", null, null),
                measure, w, w, List.of(), 1L, 0L);
            check(ledge != null && ledge.getFace() == WallFace.NORTH && ledge.getPlaneCoord() == 8,
                "The one-block ledge must take priority over the floor");
        }

        // 21b. A moving player gets a floor lyric ahead along the travel path
        {
            GridWorld w = new GridWorld();
            w.fill(-6, 6, 63, 63, 0, 14, WallCell.BACKING);
            WallProbe p = probe(0.5, 65.5, 2.0, 0, -0.45, 1, 0, 0, 0.25, 24.0, 1.0f);
            WallPlacement floor = WallLyricPlacer.INSTANCE.place(p, new WallTextContent("Running lyric", null, null),
                measure, w, w, List.of(), 1L, 0L);
            check(floor != null && floor.getFace() == WallFace.UP, "A moving player must get a floor lyric");
            WallVec3 center = floor.getCenter();
            WallVec3 eye = p.getEye();
            double distance = Math.hypot(Math.hypot(center.getX() - eye.getX(), center.getZ() - eye.getZ()),
                center.getY() - eye.getY());
            check(center.getZ() >= 7.0 && distance >= 5.5,
                "The moving floor lyric must be ahead and at least 5.5 blocks away");
        }

        // 22. A word-timed gap qualifies at exactly 4,000 ms.
        {
            LyricLine timed = new LyricLine(
                    0L, "Hold", List.of(new LyricWord(0L, 2_000L, "Hold")), null, null);
            LyricLine next = new LyricLine(6_000L, "Next", List.of(), null, null);
            WallInterludeDetector detector = new WallInterludeDetector(List.of(timed, next), 0L);

            WallSongState before = detector.resolve(2_699L);
            check(before instanceof WallSongState.Line
                            && ((WallSongState.Line) before).getIndex() == 0,
                    "22: expected line 0 one millisecond before the interlude");

            for (long at : new long[] {2_700L, 5_999L}) {
                WallSongState state = detector.resolve(at);
                check(state instanceof WallSongState.Interlude,
                        "22: expected a timed interlude at " + at);
                WallSongState.Interlude gap = (WallSongState.Interlude) state;
                check(gap.getReason() == WallInterludeReason.TIMED_GAP
                                && gap.getStartMs() == 2_700L
                                && gap.getEndExclusiveMs() == 6_000L,
                        "22: expected TIMED_GAP over [2,700, 6,000)");
            }

            WallSongState atNext = detector.resolve(6_000L);
            check(atNext instanceof WallSongState.Line
                            && ((WallSongState.Line) atNext).getIndex() == 1,
                    "22: expected line 1 at exactly 6,000 ms");

            LyricLine earlierNext = new LyricLine(5_999L, "Next", List.of(), null, null);
            WallInterludeDetector shorter = new WallInterludeDetector(
                    List.of(timed, earlierNext), 0L);
            for (long at : new long[] {2_700L, 4_000L, 5_998L}) {
                WallSongState state = shorter.resolve(at);
                check(state instanceof WallSongState.Line
                                && ((WallSongState.Line) state).getIndex() == 0,
                        "22: expected line 0 inside the 3,999 ms gap at " + at);
            }
        }

        // 23. The first explicit blank determines whether a consecutive blank run qualifies.
        {
            LyricLine opening = new LyricLine(0L, "Opening", List.of(), null, null);
            LyricLine firstBlank = new LyricLine(5_000L, "", List.of(), null, null);
            LyricLine secondBlank = new LyricLine(5_500L, "", List.of(), null, null);
            LyricLine next = new LyricLine(7_500L, "Next", List.of(), null, null);
            WallInterludeDetector detector = new WallInterludeDetector(
                    List.of(opening, firstBlank, secondBlank, next), 0L);

            for (long at : new long[] {5_000L, 5_500L, 7_499L}) {
                WallSongState state = detector.resolve(at);
                check(state instanceof WallSongState.Interlude,
                        "23: expected an explicit blank interlude at " + at);
                WallSongState.Interlude gap = (WallSongState.Interlude) state;
                check(gap.getReason() == WallInterludeReason.EXPLICIT_BLANK
                                && gap.getStartMs() == 5_000L
                                && gap.getEndExclusiveMs() == 7_500L,
                        "23: expected EXPLICIT_BLANK from the first blank to the next line");
            }

            WallSongState atNext = detector.resolve(7_500L);
            check(atNext instanceof WallSongState.Line
                            && ((WallSongState.Line) atNext).getIndex() == 3,
                    "23: expected line 3 at the end of the explicit blank interlude");

            LyricLine earlierNext = new LyricLine(7_499L, "Next", List.of(), null, null);
            WallInterludeDetector shorter = new WallInterludeDetector(
                    List.of(opening, firstBlank, secondBlank, earlierNext), 0L);
            for (long at : new long[] {5_000L, 5_499L, 5_500L, 7_498L}) {
                check(shorter.resolve(at) == WallSongState.Blank.INSTANCE,
                        "23: expected Blank.INSTANCE inside the 2,499 ms blank run at " + at);
            }
        }

        // 24. Plain LRC distinguishes a slow cadence from an isolated long gap.
        {
            long[] slowStarts = {0L, 9_800L, 20_000L, 30_000L, 40_100L, 50_000L};
            java.util.List<LyricLine> ballad = new java.util.ArrayList<>();
            for (int i = 0; i < slowStarts.length; i++) {
                ballad.add(new LyricLine(slowStarts[i], "Ballad verse " + i,
                        List.of(), null, null));
            }
            WallInterludeDetector slow = new WallInterludeDetector(ballad, 0L);
            for (int i = 0; i + 1 < slowStarts.length; i++) {
                long end = slowStarts[i + 1];
                for (long at = slowStarts[i]; at < end; at += 100L) {
                    WallSongState state = slow.resolve(at);
                    check(state instanceof WallSongState.Line
                                    && ((WallSongState.Line) state).getIndex() == i,
                            "24: expected ballad line " + i + " at " + at);
                }
                WallSongState last = slow.resolve(end - 1L);
                check(last instanceof WallSongState.Line
                                && ((WallSongState.Line) last).getIndex() == i,
                        "24: expected ballad line " + i + " through its last millisecond");
            }

            long[] starts = {0L, 2_500L, 5_000L, 7_500L, 10_000L, 24_000L,
                    26_500L, 29_000L, 31_500L, 34_000L};
            java.util.List<LyricLine> verses = new java.util.ArrayList<>();
            for (int i = 0; i < starts.length; i++) {
                verses.add(new LyricLine(starts[i], "Plain verse " + i,
                        List.of(), null, null));
            }
            WallInterludeDetector calibrated = new WallInterludeDetector(verses, 0L);
            long gapStart = starts[4] + calibrated.estimatedSungDurationMs(4) + 1_200L;
            check(gapStart < starts[5], "24: expected room for a plain LRC interlude");

            WallSongState before = calibrated.resolve(gapStart - 1L);
            check(before instanceof WallSongState.Line
                            && ((WallSongState.Line) before).getIndex() == 4,
                    "24: expected line 4 through the last millisecond of the grace period");

            for (long at : new long[] {gapStart, starts[5] - 1L}) {
                WallSongState state = calibrated.resolve(at);
                check(state instanceof WallSongState.Interlude,
                        "24: expected a plain LRC interlude at " + at);
                WallSongState.Interlude gap = (WallSongState.Interlude) state;
                check(gap.getReason() == WallInterludeReason.PLAIN_GAP
                                && gap.getStartMs() == gapStart
                                && gap.getEndExclusiveMs() == starts[5],
                        "24: expected PLAIN_GAP from estimated sung end + 1,200 ms");
            }

            for (long at : new long[] {starts[5], starts[6] - 1L}) {
                WallSongState state = calibrated.resolve(at);
                check(state instanceof WallSongState.Line
                                && ((WallSongState.Line) state).getIndex() == 5,
                        "24: expected a normal line after the isolated gap at " + at);
            }
        }

        // 25. Word-timed and calibrated plain LRC outros (known & unknown durations).
        {
            LyricLine lastTimed = new LyricLine(0L, "Final note",
                    List.of(new LyricWord(0L, 1_000L, "Final "),
                            new LyricWord(1_000L, 1_000L, "note")), null, null);
            long duration = 20_000L;
            WallInterludeDetector knownTimed = new WallInterludeDetector(List.of(lastTimed), duration);
            WallSongState stateTimed = knownTimed.resolve(duration - 1L);
            check(stateTimed instanceof WallSongState.Interlude,
                    "25: expected a word-timed outro before the known track end");
            WallSongState.Interlude outroTimed = (WallSongState.Interlude) stateTimed;
            check(outroTimed.getReason() == WallInterludeReason.OUTRO
                            && outroTimed.getStartMs() == 2_700L
                            && outroTimed.getEndExclusiveMs() == duration,
                    "25: expected OUTRO after final word + 700ms through duration");
            WallSongState beforeTimed = knownTimed.resolve(2_699L);
            check(beforeTimed instanceof WallSongState.Line
                            && ((WallSongState.Line) beforeTimed).getIndex() == 0,
                    "25: expected final line before word-timed outro");
            WallInterludeDetector unknownTimed = new WallInterludeDetector(List.of(lastTimed), 0L);
            check(unknownTimed.resolve(2_700L) instanceof WallSongState.Interlude,
                    "25: expected word-timed outro even with unknown track duration");

            java.util.List<LyricLine> plainLines = new java.util.ArrayList<>();
            for (int i = 0; i < 6; i++) {
                plainLines.add(new LyricLine(i * 2_500L, "Plain verse " + i, List.of(), null, null));
            }
            long plainDuration = 30_000L;
            WallInterludeDetector knownPlain = new WallInterludeDetector(plainLines, plainDuration);
            WallSongState plainState = knownPlain.resolve(plainDuration - 1L);
            check(plainState instanceof WallSongState.Interlude
                            && ((WallSongState.Interlude) plainState).getReason() == WallInterludeReason.OUTRO,
                    "25: expected a plain LRC outro before known track end");
            WallInterludeDetector unknownPlain = new WallInterludeDetector(plainLines, 0L);
            check(unknownPlain.resolve(plainDuration - 1L) instanceof WallSongState.Interlude,
                    "25: expected plain outro with unknown track duration");
        }

        // 26. Trail exitAll simultaneously transitions active + 11 retired placements with one timestamp.
        {
            GridWorld w = new GridWorld();
            w.fill(-8, 7, 56, 71, 20, 20, WallCell.BACKING);
            final long[] clock = {1_000_000_000L};
            WallLyricTrail trail = new WallLyricTrail(() -> clock[0]);
            trail.syncWorld(new Object());
            WallProbe p = probe(0.0, 64.0, 2.0, 0, 0, 1, 0, 0, 0, 48.0, 0.5f);
            for (int i = 0; i < 12; i++) {
                WallPlacement placed = trail.promoteOrPlace(
                        "T" + i, new WallTextContent("L" + i, null, null),
                        i * 1_000L, p, measure, w, w, 12);
                check(placed != null, "26: expected placement #" + i + " to fit in budget 12");
                clock[0] += 1_000_000_000L;
            }
            check(trail.active() != null && trail.trails().size() == 11 && trail.exiting().isEmpty(),
                    "26: expected 1 active + 11 retired placements before exitAll");

            clock[0] += 250_000_000L;
            int moved = trail.exitAll();
            check(moved == 12, "26: expected exitAll to return 12, got " + moved);
            check(trail.active() == null && trail.trails().isEmpty() && trail.exiting().size() == 12,
                    "26: expected all 12 placements in exiting queue");
            for (WallPlacement item : trail.exiting()) {
                check(Long.valueOf(clock[0]).equals(item.getExitingAtNanos()),
                        "26: expected every exiting placement to share timestamp " + clock[0]);
            }

            clock[0] += 419_000_000L;
            trail.tick(w, 12);
            check(trail.exiting().size() == 12, "26: expected all 12 still animating before 420 ms");
            clock[0] += 1_000_000L;
            trail.tick(w, 12);
            check(trail.exiting().isEmpty(), "26: expected all 12 reaped at 420 ms");
        }

        // 27. Mixed word timing groups Latin letters and preserves UTF-16 indexing.
        {
            String note = "\uD83C\uDFB5";
            String text = "你好 forever!" + note;
            LyricLine line = new LyricLine(0L, text,
                    List.of(new LyricWord(100L, 100L, "你"),
                            new LyricWord(250L, 100L, "好"),
                            new LyricWord(420L, 100L, "for"),
                            new LyricWord(580L, 100L, "ever"),
                            new LyricWord(730L, 50L, "!"),
                            new LyricWord(800L, 100L, note)),
                    null, null);
            long[] schedule = WallWordPopSchedule.build(line, 1_000L);
            String glyphs = text.replaceAll("\\s+", "");
            check(schedule.length == glyphs.length(),
                    "27: expected one entry per non-whitespace UTF-16 code unit");
            for (int i = 1; i < schedule.length; i++) {
                check(schedule[i - 1] <= schedule[i],
                        "27: expected nondecreasing timestamps at index " + i);
            }
            check(schedule[0] == 100L && schedule[1] == 250L,
                    "27: expected each CJK character at its own start");

            int latinStart = glyphs.indexOf("forever");
            for (int i = latinStart; i < latinStart + "forever".length(); i++) {
                check(schedule[i] == 420L,
                        "27: expected every letter in forever at the earliest word start");
            }

            int noteStart = glyphs.indexOf(note);
            check(schedule[noteStart] == schedule[noteStart + 1],
                    "27: expected both UTF-16 code units of the note to reveal together");
        }

        // 28. Plain LRC glyphs finish within the estimated sung duration before a gap.
        {
            LyricLine beforeGap = new LyricLine(10_000L, "春夏 秋冬", List.of(), null, null);
            WallInterludeDetector detector = new WallInterludeDetector(
                    List.of(new LyricLine(0L, "Verse one", List.of(), null, null),
                            new LyricLine(2_500L, "Verse two", List.of(), null, null),
                            new LyricLine(5_000L, "Verse three", List.of(), null, null),
                            new LyricLine(7_500L, "Verse four", List.of(), null, null),
                            beforeGap,
                            new LyricLine(24_000L, "Verse six", List.of(), null, null),
                            new LyricLine(26_500L, "Verse seven", List.of(), null, null),
                            new LyricLine(29_000L, "Verse eight", List.of(), null, null)),
                    0L);
            long estimated = detector.estimatedSungDurationMs(4);
            long interludeStart = 10_000L + estimated + 1_200L;
            WallSongState state = detector.resolve(interludeStart);
            check(state instanceof WallSongState.Interlude
                            && ((WallSongState.Interlude) state).getReason()
                                    == WallInterludeReason.PLAIN_GAP,
                    "28: expected a plain LRC interlude after the scheduled line");

            long[] schedule = WallWordPopSchedule.build(beforeGap, estimated);
            check(schedule.length == 4 && schedule[0] == 0L,
                    "28: expected four glyph timestamps starting at the line onset");
            for (int i = 1; i < schedule.length; i++) {
                check(schedule[i] >= schedule[i - 1] && schedule[i] <= estimated,
                        "28: expected glyph " + i + " within the estimated sung duration");
            }
            check(schedule[schedule.length - 1] > 0L,
                    "28: expected the plain LRC glyphs to reveal over time");
        }

        // 29. Pop samples settle at 160 ms, including glyphs pending when a line retires.
        {
            WallPopSample hidden = WallWordPopSchedule.computePop(-1.0f);
            check(!hidden.getVisible(), "29: expected a negative-age glyph to be hidden");

            WallPopSample popping = WallWordPopSchedule.computePop(40.0f);
            check(popping.getVisible() && popping.getAlpha() > 0.0f
                            && popping.getScale() > 1.0f && popping.getOffsetY() < 0.0f,
                    "29: expected the 40 ms glyph to be visible, enlarged, and raised");

            WallPopSample resting = WallWordPopSchedule.computePop(160.0f);
            check(resting.getVisible() && resting.getAlpha() == 1.0f
                            && resting.getScale() == 1.0f && resting.getOffsetY() == 0.0f,
                    "29: expected the 160 ms glyph to be fully visible at rest");

            long retiredSongOffset = 1_000L;
            long maxCharAt = 5_000L;
            check(WallWordPopSchedule.retiredGlyphAgeMs(
                            maxCharAt, retiredSongOffset, 0.0f, maxCharAt) < 0.0f,
                    "29: expected the last pending glyph to be hidden at retirement");
            for (long charAt : new long[] {1_001L, 3_000L, maxCharAt}) {
                check(WallWordPopSchedule.retiredGlyphAgeMs(
                                charAt, retiredSongOffset, 80.0f, maxCharAt) >= 0.0f,
                        "29: expected glyph " + charAt + " to start within 80 ms of retirement");
                check(WallWordPopSchedule.retiredGlyphAgeMs(
                                charAt, retiredSongOffset, 240.0f, maxCharAt) >= 160.0f,
                        "29: expected glyph " + charAt + " to settle by 240 ms after retirement");
            }
        }

        // 30. Plain LRC pop reveal tracks each line's own slot without stretching fast verses or cutting slow choruses.
        {
            List<LyricLine> song = List.of(
                    new LyricLine(1_190L, "鉄の弾が　正義の証明", List.of(), null, null),
                    new LyricLine(3_880L, "貫けば　英雄に近づいた", List.of(), null, null),
                    new LyricLine(6_710L, "その目を閉じて　触れてみれば", List.of(), null, null),
                    new LyricLine(9_270L, "同じ形　同じ体温の悪魔", List.of(), null, null),
                    new LyricLine(14_510L, "僕はダメで　あいつはいいの？", List.of(), null, null),
                    new LyricLine(17_370L, "そこに壁があっただけなのに", List.of(), null, null),
                    new LyricLine(20_020L, "生まれてしまった　運命嘆くな", List.of(), null, null),
                    new LyricLine(22_560L, "僕らはみんな　自由なんだから", List.of(), null, null),
                    new LyricLine(52_040L, "世界は残酷だ　それでも君を愛すよ", List.of(), null, null),
                    new LyricLine(62_540L, "何を犠牲にしても　それでも君を守るよ", List.of(), null, null)
            );
            WallInterludeDetector detector = new WallInterludeDetector(song, 0L);

            long fastPop = detector.popRevealDurationMs(5); // 2,650 ms slot
            check(fastPop >= 1_850L && fastPop <= 2_150L,
                    "30: expected 2.65s fast verse pop duration around 2.0s, got " + fastPop);

            long slowChorusPop = detector.popRevealDurationMs(8); // 10,500 ms slot (NOT truncated to ~6s)
            check(slowChorusPop >= 8_800L && slowChorusPop <= 9_300L,
                    "30: expected 10.5s slow chorus pop duration around 9.0s, got " + slowChorusPop);

            long preInterludePop = detector.popRevealDurationMs(7); // 29,480 ms gap triggers PLAIN_GAP
            check(preInterludePop < 10_000L && preInterludePop < detector.estimatedSungDurationMs(7),
                    "30: expected pre-interlude pop duration to stay bounded to sung estimate, got " + preInterludePop);
        }

        // 31. Phrase-pause weighting slows down across ideographic spaces and reserves 160ms settle lead.
        {
            LyricLine chorus = new LyricLine(52_040L, "世界は残酷だ\u3000それでも君を愛すよ", List.of(), null, null);
            long[] schedule = WallWordPopSchedule.build(chorus, 9_000L);
            check(schedule.length == 15, "31: expected 15 non-whitespace glyphs");
            check(schedule[schedule.length - 1] == 9_000L - 160L,
                    "31: expected final glyph onset 160ms before reveal completion, got " + schedule[schedule.length - 1]);
            long intraPhraseStep = schedule[1] - schedule[0];
            long pauseStep = schedule[6] - schedule[5]; // between だ and そ across \u3000
            check(pauseStep > intraPhraseStep + 200L,
                    "31: expected pause step across full-width space (" + pauseStep + ") > intra-phrase step (" + intraPhraseStep + ")");
        }

        // 32. Retiring or exiting a live line preserves its current song progress without flashing back to 0.
        {
            GridWorld w = new GridWorld();
            w.fill(-6, 6, 62, 67, 12, 12, WallCell.BACKING);
            final long[] clock = {1_000_000_000L};
            WallLyricTrail trail = new WallLyricTrail(() -> clock[0]);
            trail.syncWorld(new Object());
            WallProbe p = probe(0.0, 65.0, 2.0, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);

            WallPlacement line1 = trail.promoteOrPlace(
                    "R1", new WallTextContent("Line one complete", null, null), 10_000L, p, measure, w, w, 4);
            check(line1 != null, "32: expected first line placed");
            clock[0] += 5_000_000_000L;
            trail.updateSongMs(15_000L);

            WallPlacement line2 = trail.promoteOrPlace(
                    "R2", new WallTextContent("Line two starts", null, null), 15_000L, p, measure, w, w, 4);
            check(line2 != null && trail.trails().size() == 1, "32: expected line1 retired");
            WallPlacement retired1 = trail.trails().get(0);
            check(retired1.getFrozenSongMs() == 15_000L,
                    "32: expected retired line1 frozenSongMs == 15,000 ms (no backward flash), got " + retired1.getFrozenSongMs());

            float settledAge = WallWordPopSchedule.retiredGlyphAgeMs(3_800L, 15_000L - 10_000L, 0.0f, 3_800L);
            check(settledAge >= 160.0f,
                    "32: expected already-popped trailing char to remain settled at retirement, got " + settledAge);

            clock[0] += 3_000_000_000L;
            int exited = trail.exitAll(18_000L);
            check(exited == 2 && trail.exiting().size() == 2, "32: expected both lines exiting");
            check(trail.exiting().get(0).getFrozenSongMs() == 18_000L,
                    "32: expected exitAll to stamp live songMs on active line");
        }

        // 33. WallDistanceScale maps leftmost 0 to automatic 4..256-block scaling and matches manual max at 11.0.
        {
            double near = WallDistanceScale.autoRowHeightBlocks(4.0);
            double mid = WallDistanceScale.autoRowHeightBlocks(36.0);
            double far = WallDistanceScale.autoRowHeightBlocks(120.0);
            double maxAuto = WallDistanceScale.autoRowHeightBlocks(256.0);
            check(near == 0.38 && mid > 1.5 && far > 5.0 && maxAuto >= 10.5 && maxAuto <= 11.0,
                    "33: expected smooth auto row-height curve from 0.38 to ~11.0, got "
                            + near + ", " + mid + ", " + far + ", " + maxAuto);
            check(WallDistanceScale.targetRowHeightBlocks(0.0f, 256.0, 1.0f) == maxAuto,
                    "33: expected slider=0 to invoke auto scaling");
            check(Math.abs(WallDistanceScale.targetRowHeightBlocks(11.0f, 20.0, 1.0f) - 11.0) < 1e-6,
                    "33: expected manual slider max 11.0f to equal 256-block auto ceiling");
        }

        // 34. 256-block distant megabase wall placement & unloaded chunk stopping
        {
            GridWorld w = new GridWorld();
            w.fill(-24, 24, 54, 78, 220, 220, WallCell.BACKING);
            WallProbe p = probe(0.0, 65.0, 0.0, 0, 0, 1, 0, 0, 0, 256.0, 0.0f);
            WallPlacement distant = WallLyricPlacer.INSTANCE.place(
                    p, new WallTextContent("Factory Wall 220", null, null), measure, w, w, List.of(), 1L, 0L);
            check(distant != null && distant.getFace() == WallFace.NORTH && distant.getPlaneCoord() == 220
                            && distant.getScale() * WallLyricPlacer.ROW_HEIGHT >= 6.0f,
                    "34: expected auto-scaled large lyric on 220-block distant wall");

            GridWorld unloaded = new GridWorld();
            unloaded.fill(-24, 24, 54, 78, 160, 160, WallCell.UNLOADED);
            unloaded.fill(-24, 24, 54, 78, 220, 220, WallCell.BACKING);
            check(WallLyricPlacer.INSTANCE.findCandidates(p, unloaded).isEmpty(),
                    "34: unloaded chunk boundary must stop rays safely");
        }

        // 35. Avoid bottom-center hotbar zone when upper wall space is available
        {
            GridWorld w = new GridWorld();
            w.fill(-5, 5, 58, 72, 12, 12, WallCell.BACKING);
            // Eye at Y=67 looking horizontally along +Z: bottom-center wall hits Y=60..62 (below crosshair/hotbar)
            WallProbe p = probe(0.0, 67.0, 0.0, 0, 0, 1, 0, 0, 0.2, 36.0, 0.0f);
            WallPlacement upper = WallLyricPlacer.INSTANCE.place(
                    p, new WallTextContent("Keep clear of hotbar", null, null), measure, w, w, List.of(), 1L, 0L);
            check(upper != null && upper.getCenter().getY() >= 64.0,
                    "35: expected moving placement above bottom-center hotbar zone, got Y="
                            + (upper == null ? "null" : upper.getCenter().getY()));
        }

        // 36. Stationary viewer looking at wide panorama spreads consecutive lines across distinct walls/regions
        {
            GridWorld w = new GridWorld();
            // Center wall + Left wall + Right wall in FOV
            w.fill(-5, 5, 62, 70, 14, 14, WallCell.BACKING);
            w.fill(-16, -7, 62, 70, 12, 12, WallCell.BACKING);
            w.fill(7, 16, 62, 70, 12, 12, WallCell.BACKING);
            WallProbe p = probe(0.0, 66.0, 0.0, 0, 0, 1, 0, 0, 0, 36.0, 0.0f);
            var placed = new java.util.ArrayList<WallPlacement>();
            for (int i = 0; i < 3; i++) {
                WallPlacement next = WallLyricPlacer.INSTANCE.place(
                        p, new WallTextContent("Spread line " + i, null, null),
                        measure, w, w, placed, (i + 1) * 1_000_000_000L, i * 2000L);
                check(next != null, "36: expected spread placement #" + i);
                placed.add(next);
            }
            double minX = placed.stream().mapToDouble(it -> it.getCenter().getX()).min().orElse(0.0);
            double maxX = placed.stream().mapToDouble(it -> it.getCenter().getX()).max().orElse(0.0);
            check(maxX - minX >= 8.0,
                    "36: expected 3 stationary placements to spread across left/center/right walls, got X span="
                            + (maxX - minX));
        }

        // 37. Mining a block behind an existing wall lyric keeps it alive and folds glyphs along the U-shaped notch
        {
            GridWorld w = new GridWorld();
            w.fill(-4, 4, 64, 64, 10, 11, WallCell.BACKING);
            WallProbe p = probe(0.5, 64.5, 4.0, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
            WallPlacement placed = WallLyricPlacer.INSTANCE.place(
                    p, new WallTextContent("Ledge conform test line", null, null), measure, w, w, List.of(), 1L, 0L);
            check(placed != null && placed.getFace() == WallFace.NORTH && placed.getPlaneCoord() == 10,
                    "37: expected initial ledge placement");
            int minedX = (int) Math.floor(placed.getCenter().getX());
            w.set(minedX, 64, 10, WallCell.OPEN);
            check(!WallSurfaceFold.INSTANCE.isFlat(placed, w),
                    "37: mining the center block must mark the ledge non-flat");
            check(WallLyricPlacer.INSTANCE.isSupported(placed, w),
                    "37: mining the center block with solid backing behind must keep the lyric supported");

            GridWorld notch = new GridWorld();
            notch.fill(-3, 3, 64, 64, 10, 11, WallCell.BACKING);
            notch.set(0, 64, 10, WallCell.OPEN);
            WallPlacement centered = foldPlacement(WallFace.NORTH, 10, new WallVec3(0.5, 64.5, 10.0),
                    new WallBounds(-2.0, 1.0, 64.1, 64.9));
            double off = WallLyricPlacer.SURFACE_OFFSET;
            FoldedGlyphPose leftFront = WallSurfaceFold.INSTANCE.resolve(centered, -2.0, 0.0, off, notch);
            FoldedGlyphPose leftInner = WallSurfaceFold.INSTANCE.resolve(centered, -0.8, 0.0, off, notch);
            FoldedGlyphPose backWall = WallSurfaceFold.INSTANCE.resolve(centered, 0.0, 0.0, off, notch);
            FoldedGlyphPose rightInner = WallSurfaceFold.INSTANCE.resolve(centered, 0.8, 0.0, off, notch);
            FoldedGlyphPose rightFront = WallSurfaceFold.INSTANCE.resolve(centered, 2.0, 0.0, off, notch);
            check(leftFront.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && Math.abs(leftFront.getPos().getZ() - (10.0 - off)) < 1e-6,
                    "37: left segment stays on front north face");
            check(leftInner.getFrame().getNormal().equals(new WallInt3(-1, 0, 0)),
                    "37: left notch wall folds onto west face");
            check(backWall.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && Math.abs(backWall.getPos().getZ() - (11.0 - off)) < 1e-6,
                    "37: notch center re-anchors onto back north face");
            check(rightInner.getFrame().getNormal().equals(new WallInt3(1, 0, 0)),
                    "37: right notch wall folds onto east face");
            check(rightFront.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && Math.abs(rightFront.getPos().getZ() - (10.0 - off)) < 1e-6,
                    "37: right segment exits notch back onto front north face");

            WallPlacement sideAnchored = foldPlacement(WallFace.NORTH, 10, new WallVec3(1.5, 64.5, 10.0),
                    new WallBounds(-2.0, 2.0, 64.1, 64.9));
            FoldedGlyphPose walkLeftFront = WallSurfaceFold.INSTANCE.resolve(sideAnchored, 0.0, 0.0, off, notch);
            FoldedGlyphPose walkLeftInner = WallSurfaceFold.INSTANCE.resolve(sideAnchored, 0.8, 0.0, off, notch);
            FoldedGlyphPose walkBack = WallSurfaceFold.INSTANCE.resolve(sideAnchored, 2.0, 0.0, off, notch);
            FoldedGlyphPose walkRightInner = WallSurfaceFold.INSTANCE.resolve(sideAnchored, 2.8, 0.0, off, notch);
            FoldedGlyphPose walkRightFront = WallSurfaceFold.INSTANCE.resolve(sideAnchored, 3.8, 0.0, off, notch);
            check(walkLeftFront.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && walkLeftInner.getFrame().getNormal().equals(new WallInt3(-1, 0, 0))
                            && walkBack.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && walkRightInner.getFrame().getNormal().equals(new WallInt3(1, 0, 0))
                            && walkRightFront.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && Math.abs(walkBack.getPos().getZ() - (11.0 - off)) < 1e-6
                            && Math.abs(walkRightFront.getPos().getZ() - (10.0 - off)) < 1e-6,
                    "37: side-anchored walk must complete all 4 folds cleanly across a 1-block notch");
        }

        // 38. Multi-row recess stays upright, protruding block pushes text forward, and full demolition prunes it
        {
            GridWorld w = new GridWorld();
            w.fill(-3, 3, 64, 65, 10, 11, WallCell.BACKING);
            w.set(0, 64, 10, WallCell.OPEN);
            double off = WallLyricPlacer.SURFACE_OFFSET;
            WallPlacement tall = foldPlacement(WallFace.NORTH, 10, new WallVec3(0.5, 65.0, 10.0),
                    new WallBounds(-2.0, 1.0, 64.1, 65.9));
            check(WallLyricPlacer.INSTANCE.isSupported(tall, w), "38: partial recess must remain supported");
            FoldedGlyphPose topRow = WallSurfaceFold.INSTANCE.resolve(tall, 0.0, 0.5, off, w);
            FoldedGlyphPose bottomRow = WallSurfaceFold.INSTANCE.resolve(tall, 0.0, -0.5, off, w);
            check(topRow.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && Math.abs(topRow.getPos().getZ() - (10.0 - off)) < 1e-6,
                    "38: intact top row stays on front north face");
            check(bottomRow.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && Math.abs(bottomRow.getPos().getZ() - (11.0 - off)) < 1e-6,
                    "38: mined bottom row recesses upright onto back north face instead of flipping to ceiling");

            GridWorld bump = new GridWorld();
            bump.fill(-3, 3, 64, 64, 10, 11, WallCell.BACKING);
            bump.set(0, 64, 9, WallCell.BACKING);
            WallPlacement ledge = foldPlacement(WallFace.NORTH, 10, new WallVec3(0.5, 64.5, 10.0),
                    new WallBounds(-2.0, 1.0, 64.1, 64.9));
            check(WallLyricPlacer.INSTANCE.isSupported(ledge, bump), "38: protruding block in front remains supported");
            FoldedGlyphPose bumpedCenter = WallSurfaceFold.INSTANCE.resolve(ledge, 0.0, 0.0, off, bump);
            FoldedGlyphPose bumpedRight = WallSurfaceFold.INSTANCE.resolve(ledge, 2.0, 0.0, off, bump);
            check(bumpedCenter.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && Math.abs(bumpedCenter.getPos().getZ() - (9.0 - off)) < 1e-6,
                    "38: protruding block re-anchors center onto front block z=9");
            check(bumpedRight.getFrame().getNormal().equals(new WallInt3(0, 0, -1))
                            && Math.abs(bumpedRight.getPos().getZ() - (10.0 - off)) < 1e-6,
                    "38: walking past protruding block wraps back onto main wall z=10");

            bump.fill(-3, 3, 64, 65, 9, 11, WallCell.OPEN);
            check(!WallLyricPlacer.INSTANCE.isSupported(ledge, bump),
                    "38: demolishing the entire wall leaves empty air and must fail support check");
        }

        System.out.println("All 38 wall lyric regression checks passed.");
    }
}
