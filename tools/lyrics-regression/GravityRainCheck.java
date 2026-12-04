import dangomusicce.lyrics.*;
import dangomusicce.platform.WallCell;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class GravityRainCheck {

    private static final class GridWorld implements WallCellQuery {
        private final Map<Long, WallCell> cells = new HashMap<>();

        private static long key(int x, int y, int z) {
            return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | ((long) y & 0xFFFL);
        }

        void set(int x, int y, int z, WallCell cell) {
            cells.put(key(x, y, z), cell);
        }

        @Override
        public WallCell cell(int x, int y, int z) {
            return cells.getOrDefault(key(x, y, z), WallCell.OPEN);
        }
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    public static void main(String[] args) {
        // 1. CJK per-char tokenization, punctuation attachment, and English whole-word drops
        List<RainToken> cjk = GravityRainLayout.INSTANCE.tokenize("「雨落」夜空！");
        check(cjk.size() == 4
                && cjk.get(0).getText().equals("「雨")
                && cjk.get(1).getText().equals("落」")
                && cjk.get(2).getText().equals("夜")
                && cjk.get(3).getText().equals("空！"),
            "CJK should emit one vertical drop per character while keeping punctuation attached: " + cjk);

        List<RainToken> english = GravityRainLayout.INSTANCE.tokenize("Falling slowly into \"dawn,\"");
        check(english.size() == 4
                && english.get(0).getText().equals("Falling")
                && english.get(1).getText().equals("slowly")
                && english.get(2).getText().equals("into")
                && english.get(3).getText().equals("\"dawn,\""),
            "English words must stay intact as individual drops: " + english);

        List<RainToken> mixed = GravityRainLayout.INSTANCE.tokenize("Hello 世界");
        check(mixed.size() == 3
                && mixed.get(0).getText().equals("Hello")
                && !mixed.get(0).isCjk()
                && mixed.get(1).getText().equals("世")
                && mixed.get(1).isCjk()
                && mixed.get(2).getText().equals("界")
                && mixed.get(2).isCjk(),
            "Mixed lyric should combine whole English word and individual CJK drops: " + mixed);

        List<RainToken> letters = GravityRainLayout.INSTANCE.tokenize("Hi you!", true);
        check(letters.size() == 5
                && letters.get(0).getText().equals("H") && !letters.get(0).isCjk() && !letters.get(0).getSpaceBefore()
                && letters.get(1).getText().equals("i") && !letters.get(1).isCjk() && !letters.get(1).getSpaceBefore()
                && letters.get(2).getText().equals("y") && !letters.get(2).isCjk() && letters.get(2).getSpaceBefore()
                && letters.get(3).getText().equals("o") && !letters.get(3).isCjk() && !letters.get(3).getSpaceBefore()
                && letters.get(4).getText().equals("u!") && !letters.get(4).isCjk() && !letters.get(4).getSpaceBefore(),
            "Letter-by-letter English mode should emit single-letter tokens with spaceBefore on new words: " + letters);

        // 2. No-split default vs multi-column splitting & right-to-left reading order
        List<RainToken> longCjk = GravityRainLayout.INSTANCE.tokenize("一二三四五六七八九十");
        List<RainColumnSpec> unsplit = GravityRainLayout.INSTANCE.splitColumns(longCjk, false, 8);
        check(unsplit.size() == 1 && unsplit.get(0).getTokens().size() == 10,
            "Split disabled should keep all 10 drops in 1 vertical column");

        List<RainColumnSpec> cols = GravityRainLayout.INSTANCE.splitColumns(longCjk, true, 8);
        check(cols.size() == 2 && cols.get(0).getTokens().size() == 5 && cols.get(1).getTokens().size() == 5,
            "10 drops with max 8 per column should split evenly into 5 + 5 when enabled");
        double col0X = GravityRainLayout.INSTANCE.columnLateralOffset(0, 3, 1.2);
        double col1X = GravityRainLayout.INSTANCE.columnLateralOffset(1, 3, 1.2);
        double col2X = GravityRainLayout.INSTANCE.columnLateralOffset(2, 3, 1.2);
        check(col0X > col1X && col1X > col2X && Math.abs(col1X) < 1e-6,
            "Columns must read right-to-left (column 0 > column 1 > column 2)");

        // 2b. Locked spawn-time glyph scale (Auto scales monotonically with spawn distance; fixed stays constant)
        float auto8 = GravityRainLayout.INSTANCE.worldGlyphScale(0f, 8.0);
        float auto16 = GravityRainLayout.INSTANCE.worldGlyphScale(0f, 16.0);
        float auto24 = GravityRainLayout.INSTANCE.worldGlyphScale(0f, 24.0);
        float auto32 = GravityRainLayout.INSTANCE.worldGlyphScale(0f, 32.0);
        float fixedNear = GravityRainLayout.INSTANCE.worldGlyphScale(1.0f, 8.0);
        float fixedFar = GravityRainLayout.INSTANCE.worldGlyphScale(1.0f, 24.0);
        check(auto8 < auto16 && auto16 < auto24 && auto24 < auto32
                && auto24 / auto8 > 2.6f && Math.abs(fixedNear - fixedFar) < 1e-6f,
            "Auto scale must grow strongly with spawn distance (24m vs 8m) while fixed scale remains constant");

        // 2b-ii. Weighted random depth/height in [8, 32] favoring [16, 32], plus column-length auto ripple scale
        java.util.Random sampleRng = new java.util.Random(123L);
        int farDepths = 0;
        int highDrops = 0;
        for (int i = 0; i < 400; i++) {
            double d = GravityRainLayout.INSTANCE.sampleRandomDepth(sampleRng);
            double h = GravityRainLayout.INSTANCE.sampleRandomDropHeight(sampleRng);
            check(d >= 8.0 && d <= 32.0, "Random depth must stay in [8, 32]: " + d);
            check(h >= 8.0 && h <= 32.0, "Random drop height must stay in [8, 32]: " + h);
            if (d >= 16.0) farDepths++;
            if (h >= 16.0) highDrops++;
        }
        check(farDepths > 280 && highDrops > 280,
            "Random depth and height must favor [16, 32]: far=" + farDepths + " high=" + highDrops);

        double shortRippleSum = 0.0;
        double longRippleSum = 0.0;
        for (int i = 0; i < 100; i++) {
            float sr = GravityRainLayout.INSTANCE.autoRippleScale(3, sampleRng);
            float lr = GravityRainLayout.INSTANCE.autoRippleScale(18, sampleRng);
            check(sr >= 0.50f && sr <= 1.85f && lr >= 0.50f && lr <= 1.85f, "Auto ripple scale bounds");
            shortRippleSum += sr;
            longRippleSum += lr;
        }
        check(shortRippleSum > longRippleSum, "Shorter columns must average larger auto ripples than long columns");

        // 2b-iii. Tighter vertical unit spacing for English words and letter-by-letter mode
        double[] letterOffsets = GravityRainLayout.INSTANCE.columnUnitOffsets(letters, true);
        check(Math.abs((letterOffsets[1] - letterOffsets[0]) - 0.70) < 1e-6
                && Math.abs((letterOffsets[2] - letterOffsets[1]) - 1.30) < 1e-6,
            "Letter mode must use tight 0.70 intra-word step and 1.30 word-gap step");
        double[] wordOffsets = GravityRainLayout.INSTANCE.columnUnitOffsets(english, false);
        check(Math.abs((wordOffsets[1] - wordOffsets[0]) - 0.86) < 1e-6,
            "Word mode must use 0.86 vertical step between English words");

        // 2c. Multi-line lookahead stops before any interlude
        List<LyricLine> song = List.of(
            new LyricLine(1000L, "Line zero", List.of(new LyricWord(0L, 1200L, "Line zero")), null, null),
            new LyricLine(2500L, "Line one", List.of(new LyricWord(0L, 1200L, "Line one")), null, null),
            new LyricLine(4000L, "Line two", List.of(new LyricWord(0L, 1200L, "Line two")), null, null),
            new LyricLine(14000L, "After gap", List.of(new LyricWord(0L, 1200L, "After gap")), null, null)
        );
        WallInterludeDetector detector = new WallInterludeDetector(song, 0L);
        List<Integer> beforeGap = GravityRainLayout.INSTANCE.upcomingLineIndices(song, detector, 1, 3, 14_000L);
        check(beforeGap.equals(List.of(1, 2)),
            "Multi-line lookahead must include consecutive lines [1, 2] and stop before the interlude: " + beforeGap);

        // 2d. Up to 8 simultaneous lines lookahead when lines stay continuous, stopping before interlude
        java.util.ArrayList<LyricLine> tenLines = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) {
            long ms = 1000L + i * 2500L;
            tenLines.add(new LyricLine(ms, "Line " + i, List.of(new LyricWord(ms, 2000L, "Line " + i)), null, null));
        }
        tenLines.add(new LyricLine(40_000L, "After long gap", List.of(new LyricWord(40_000L, 2000L, "After long gap")), null, null));
        WallInterludeDetector eightDetector = new WallInterludeDetector(tenLines, 0L);
        List<Integer> eightWindow = GravityRainLayout.INSTANCE.upcomingLineIndices(tenLines, eightDetector, 0, 8, 36_000L);
        check(eightWindow.equals(List.of(0, 1, 2, 3, 4, 5, 6, 7)),
            "Up to 8 continuous lines should populate lookahead window: " + eightWindow);
        List<Integer> cappedAtGap = GravityRainLayout.INSTANCE.upcomingLineIndices(tenLines, eightDetector, 4, 8, 36_000L);
        check(cappedAtGap.equals(List.of(4, 5, 6, 7, 8)),
            "8-line lookahead must still stop before the interlude gap: " + cappedAtGap);

        // 3. 3-phase gravity kinematics: Waiting -> Fast plunge -> Slow drift -> Accelerated fall -> Ground impact
        double spawnY = 78.0;
        double entryY = 66.5;
        double groundY = 64.0;
        double slowSpeed = GravityRainLayout.INSTANCE.computeSlowSpeed(entryY, groundY, 4.0);
        check(slowSpeed > 0.0 && slowSpeed <= 0.22, "Slow drift speed should stay gentle and positive: " + slowSpeed);

        RainDropSample waiting = GravityRainLayout.INSTANCE.sampleDrop(
            -0.05f, null, spawnY, entryY, groundY, slowSpeed,
            GravityRainLayout.DEFAULT_PLUNGE_DURATION_SEC, GravityRainLayout.DEFAULT_GRAVITY);
        check(waiting.getPhase() == RainPhase.WAITING && waiting.getAlpha() == 0f,
            "Negative age should be hidden WAITING");

        RainDropSample plungeEarly = GravityRainLayout.INSTANCE.sampleDrop(
            0.05f, null, spawnY, entryY, groundY, slowSpeed,
            GravityRainLayout.DEFAULT_PLUNGE_DURATION_SEC, GravityRainLayout.DEFAULT_GRAVITY);
        RainDropSample plungeHalf = GravityRainLayout.INSTANCE.sampleDrop(
            0.15f, null, spawnY, entryY, groundY, slowSpeed,
            GravityRainLayout.DEFAULT_PLUNGE_DURATION_SEC, GravityRainLayout.DEFAULT_GRAVITY);
        check(plungeEarly.getPhase() == RainPhase.PLUNGING && plungeHalf.getPhase() == RainPhase.PLUNGING
                && plungeHalf.getY() < plungeEarly.getY() && plungeEarly.getScaleY() > plungeHalf.getScaleY(),
            "Plunge should fall rapidly and lose vertical stretch as it brakes into view");

        RainDropSample driftStart = GravityRainLayout.INSTANCE.sampleDrop(
            0.35f, null, spawnY, entryY, groundY, slowSpeed,
            GravityRainLayout.DEFAULT_PLUNGE_DURATION_SEC, GravityRainLayout.DEFAULT_GRAVITY);
        RainDropSample driftLate = GravityRainLayout.INSTANCE.sampleDrop(
            3.35f, null, spawnY, entryY, groundY, slowSpeed,
            GravityRainLayout.DEFAULT_PLUNGE_DURATION_SEC, GravityRainLayout.DEFAULT_GRAVITY);
        check(driftStart.getPhase() == RainPhase.DRIFTING && driftLate.getPhase() == RainPhase.DRIFTING
                && driftLate.getY() < driftStart.getY() && driftLate.getY() >= groundY + 0.35,
            "Drift should descend gently while holding above ground until release");

        float releaseAt = 3.5f;
        RainDropSample falling = GravityRainLayout.INSTANCE.sampleDrop(
            3.70f, releaseAt, spawnY, entryY, groundY, slowSpeed,
            GravityRainLayout.DEFAULT_PLUNGE_DURATION_SEC, GravityRainLayout.DEFAULT_GRAVITY);
        check(falling.getPhase() == RainPhase.FALLING && !falling.getImpacted() && falling.getY() < driftLate.getY(),
            "After release gravity should accelerate the drop rapidly toward the ground");

        RainDropSample impacted = GravityRainLayout.INSTANCE.sampleDrop(
            4.10f, releaseAt, spawnY, entryY, groundY, slowSpeed,
            GravityRainLayout.DEFAULT_PLUNGE_DURATION_SEC, GravityRainLayout.DEFAULT_GRAVITY);
        check(impacted.getPhase() == RainPhase.IMPACTED && impacted.getImpacted()
                && Math.abs(impacted.getY() - groundY) < 1e-6,
            "Drop must mark IMPACTED at exact groundY");

        // 4. Column bounds detect real floor top and indoor ceiling
        GridWorld room = new GridWorld();
        room.set(4, 63, 12, WallCell.BACKING);
        room.set(4, 70, 12, WallCell.BACKING);
        RainColumnBounds indoor = GravityRainLayout.INSTANCE.probeColumnBounds(4.5, 12.5, 65.5, 12.0, room);
        check(indoor.getHasGround() && indoor.getGroundY() == 64.0
                && indoor.getCeilingY() != null && indoor.getCeilingY() == 70.0,
            "Indoor bounds must find both ground top y=64 and ceiling bottom y=70");

        GridWorld openAir = new GridWorld();
        RainColumnBounds voidBounds = GravityRainLayout.INSTANCE.probeColumnBounds(0.5, 0.5, 65.5, 12.0, openAir);
        check(!voidBounds.getHasGround() && voidBounds.getCeilingY() == null,
            "Open air column should report hasGround=false and no ceiling");

        // 4b. High-altitude player (e.g. 77 blocks above terrain) and steep rising hillside still find real ground and impact
        GridWorld highWorld = new GridWorld();
        highWorld.set(4, 63, 12, WallCell.BACKING);
        RainColumnBounds highBounds = GravityRainLayout.INSTANCE.probeColumnBounds(4.5, 12.5, 140.0, 20.0, highWorld);
        check(highBounds.getHasGround() && highBounds.getGroundY() == 64.0,
            "High-altitude probe must scan past 28 blocks to find ground at y=64");
        RainDropSample highMidFall = GravityRainLayout.INSTANCE.sampleDrop(
            5.1f, 3.5f, 156.0, 140.0, highBounds.getGroundY(), 0.2,
            GravityRainLayout.DEFAULT_PLUNGE_DURATION_SEC, GravityRainLayout.DEFAULT_GRAVITY, true);
        check(highMidFall.getPhase() == RainPhase.FALLING && highMidFall.getAlpha() == 1f && !highMidFall.getImpacted(),
            "Grounded high-altitude drops must stay fully visible past dt=1.35s until ground impact");
        RainDropSample highImpact = GravityRainLayout.INSTANCE.sampleDrop(
            6.0f, 3.5f, 156.0, 140.0, highBounds.getGroundY(), 0.2,
            GravityRainLayout.DEFAULT_PLUNGE_DURATION_SEC, GravityRainLayout.DEFAULT_GRAVITY, true);
        check(highImpact.getPhase() == RainPhase.IMPACTED && highImpact.getImpacted()
                && Math.abs(highImpact.getY() - 64.0) < 1e-6,
            "Grounded high-altitude drop must impact exact groundY=64 to spawn ripples");

        GridWorld steepHill = new GridWorld();
        for (int by = 60; by <= 74; by++) steepHill.set(2, by, 8, WallCell.BACKING);
        RainColumnBounds hillBounds = GravityRainLayout.INSTANCE.probeColumnBounds(2.5, 8.5, 68.0, 16.0, steepHill);
        check(hillBounds.getHasGround() && hillBounds.getGroundY() == 75.0,
            "Steep rising hillside probe must find terrain top at y=75");

        // 5. Anti-clustering spot picker avoids consecutive repeats and distributes across full spread including 35-50 wings
        java.util.ArrayList<RecentRainSpot> history = new java.util.ArrayList<>();
        java.util.ArrayList<Double> chosenOffsets = new java.util.ArrayList<>();
        java.util.Set<Integer> buckets = new java.util.HashSet<>();
        java.util.Random rng = new java.util.Random(42L);
        int outerWingHits = 0;
        for (int i = 0; i < 30; i++) {
            RainSpotCandidate spot = GravityRainLayout.INSTANCE.chooseSpreadSpot(
                -1.0, null, 0, 1, List.of(), history, 0.0, 0.0, 0.0, rng);
            chosenOffsets.add(spot.getOffsetDeg());
            if (Math.abs(spot.getOffsetDeg()) >= 35.0) outerWingHits++;
            check(Math.abs(spot.getOffsetDeg()) <= 50.001, "Random spread angle must stay within +/-50 deg");
            check(spot.getDepth() >= 8.0 && spot.getDepth() <= 32.0, "Random spot depth must stay in [8, 32]");
            if (i > 0) {
                double step = Math.abs(chosenOffsets.get(i) - chosenOffsets.get(i - 1));
                check(step >= 8.0, "Consecutive drops must not spawn in the same spot (step=" + step + ")");
            }
            if (i < 6) {
                buckets.add((int) Math.floor((spot.getOffsetDeg() + 50.0) / 15.0));
            }
            double rad = Math.toRadians(spot.getOffsetDeg());
            history.add(new RecentRainSpot(-Math.sin(rad) * spot.getDepth(), Math.cos(rad) * spot.getDepth(),
                spot.getOffsetDeg(), spot.getDepth()));
            if (history.size() > 6) history.remove(0);
        }
        check(outerWingHits >= 8 && buckets.size() >= 4,
            "Random spread must weight 35-50 deg outer wings while avoiding clustering: outerHits=" + outerWingHits);

        System.out.println("Gravity rain tokenization, kinematics, and surface probe checks passed.");
    }
}
