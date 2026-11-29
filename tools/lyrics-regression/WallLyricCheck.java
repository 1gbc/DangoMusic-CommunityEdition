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
            WallProbe p = probe(0.5, 65.0, 2.0, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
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
            WallProbe p = probe(0.0, 65.0, 0.0, 0, 0, 1, 0, 0, 0, 128.0, 1.0f);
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
            WallProbe p = probe(0.5, 65.0, 2.0, 0, 0, 1, 0, 0, 0, 24.0, 1.0f);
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

        System.out.println("All 21 wall lyric regression checks passed.");
    }
}
