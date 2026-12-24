package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Barebones flat concrete testfield generator for Superflat worlds.
 * Supports:
 * - Legacy single-runway testfield (/autoland testfield [180..450])
 * - 5 diverse multi-runway / bizarre-stand test airports (dual, triple, cross, vee, scissors)
 * - 1 extreme stress-test airport (extreme) covering damaged/low-fuel MAYDAY, 4-tier runway lengths,
 *   orthogonal crossing conflict, blind-end short runway, and dead-end corridor heavy/light inversion.
 */
public final class TestFieldBuilder {
    public static final String TESTFIELD_NAME = "单跑道极限测试场";

    public enum Preset {
        DUAL("dual", "测试场1·双跑道不对称分流",
                "双平行跑道(420m重+340m轻) + 南10/西4/中3重型不对称三区，测双跑道分流/重型占座/远端先发"),
        TRIPLE("triple", "测试场2·三跑道星形多机区",
                "3跑道(北460m+南340m+东320m南北向) + 四象限星形+中岛背靠背15机位，测多跑道遍历与异向几何"),
        CROSS("cross", "测试场3·十字交叉+民航指廊",
                "360m东西×360m南北正交十字双跑道 + 两根无旁路单线民航双侧鱼骨指廊(12位)，测十字互斥与指廊防顶牛"),
        VEE("vee", "测试场4·V字交汇+盲端峡谷",
                "V字近距交汇双跑道(端点间距26.9m<30m) + 280m单头盲端无平行滑行道 + U形外圈12机位"),
        SCISSORS("scissors", "测试场5·东岸剪刀对顶+外绕环路",
                "双跑道(410m+340m) + 西6/南6/东4/中2重型 + 西侧外绕返程环路，测+60s反向罚分与外绕隔离"),
        EXTREME("extreme", "测试场6·极端受损与地狱边界",
                "5跑道全档(130m禁飞陷阱+185m盲端急刹+340m十字×2+620m超长) + 120m死胡同重轻倒挂 + 真残血/低油MAYDAY机队"),
        CROSSING("crossing", "测试场7·同侧近距双跑道+横穿内跑道",
                "同侧机坪(10轻+4重全在南侧) + 近距双平行跑道(间距120m<200m) + 滑行道横穿内跑道/绕端对比"),
        BOWTIE("bowtie", "地狱场8·蝴蝶结独木桥割边+三跑道闭包",
                "140m唯一单线割边独木桥(西重东轻强制双向对冲) + A/B/C三跑道交叉+22m传递闭包互斥"),
        LABYRINTH("labyrinth", "地狱场9·直线28m迷宫错觉陷阱",
                "RW-TRAP直线仅32m但滑行迷宫绕路680m+S发卡弯 vs RW-FAST直线210m直通，专抓欧氏距离偷懒"),
        CHAOS("chaos", "地狱场10·6架MAYDAY并发海啸+贴线地雷",
                "6架真MAYDAY(3残血+3低油)并发抢道 + 145m/259m/555m贴门禁1~5m边界地雷"),
        COMB("comb", "地狱场11·16机22格贴脸梳齿+盲端顶死",
                "16机22格极限贴脸面对面出库汇入唯一T字口 + 235m/240m双短保守盲端回库迎头顶牛"),
        PHANTOM("phantom", "地狱场12·口字四跑道环形互斥+伪RET陷阱",
                "口字四跑道四角间距28.3m<30m环形互斥闭环 + 逆向135°伪斜道陷阱 + 16机风车四向混编"),
        CIRCUS("circus", "地狱场13·环流套娃独木转盘",
                "内圈单线八边转盘+唯一90m出口+外圈八边配发环 + 140m死胡同梳齿里2架重型被4架轻型倒挂,测环流对冲/Corridor令牌/PBS优先级交换"),
        LADDER("ladder", "地狱场14·梯墙刀阵K4互斥团",
                "2条26m近距平行(EW)+2条26m十字穿越(NS)构成4跑道K4完全互斥团(单机串行) + 26m梯墙只留东侧单端绕行 + 4架重型只能走960m绕行去重型跑道"),
        RAZOR("razor", "地狱场15·剃刀边界地雷海啸",
                "150.0/211.53846153846155/230.0/550.0/549.9m五级门禁地雷 + 200m/199m间隔刀刃 + 15.0m擦线滑行道 + 24机起降混合海啸,测浮点边界与混流");

        public final String key;
        public final String displayName;
        public final String summary;

        Preset(String key, String displayName, String summary) {
            this.key = key;
            this.displayName = displayName;
            this.summary = summary;
        }

        public static Preset byKey(String key) {
            if (key == null) return null;
            String norm = key.trim().toLowerCase(Locale.ROOT);
            for (Preset p : values()) {
                if (p.key.equals(norm)) return p;
            }
            return null;
        }
    }

    public enum StandRole {
        LIGHT,
        HEAVY,
        MAYDAY_DAMAGED,
        MAYDAY_LOW_FUEL
    }

    public record StandSpec(AirportConfig.Airport.Hangar hangar, StandRole role) {}

    public record PresetSpec(Preset preset, AirportConfig.Airport airport, List<StandSpec> stands,
                             double[][] returnLoopSegments, int originX, int originY, int originZ) {}

    private TestFieldBuilder() {}

    // =========================================================================
    // Public command entry points
    // =========================================================================

    public static int listPresets(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("§6========== [交接17 · 多跑道与极端测试机场列表] =========="));
        for (Preset p : Preset.values()) {
            player.sendSystemMessage(Component.literal(String.format("§e/autoland testfield %-8s §f- %s", p.key, p.displayName)));
            player.sendSystemMessage(Component.literal("  §7" + p.summary));
        }
        player.sendSystemMessage(Component.literal("§a/autoland testfield all      §f- 一次性间隔 1800 格铺出全部 " + Preset.values().length + " 座机场并输出 /tp 坐标"));
        player.sendSystemMessage(Component.literal("§c/autoland testfield hell     §f- 一次性铺出 5 座红队对抗地狱场 (bowtie/labyrinth/chaos/comb/phantom)"));
        player.sendSystemMessage(Component.literal("§7(原有 /autoland testfield [180..450] 单跑道测试场依然保留)"));
        return 1;
    }

    public static int buildPreset(ServerPlayer player, String key) {
        Preset preset = Preset.byKey(key);
        if (preset == null) {
            player.sendSystemMessage(Component.literal("§c未知测试机场预设: " + key + "，输入 /autoland testfield list 查看全部预设。"));
            return 0;
        }
        ServerLevel level = player.serverLevel();
        int ox = (int) Math.floor(player.getX());
        int oy = (int) Math.floor(player.getY()) - 1;
        int oz = (int) Math.floor(player.getZ()) + 160;
        return buildAndAnnounce(player, level, preset, ox, oy, oz);
    }

    public static int buildAllPresets(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        int baseX = (int) Math.floor(player.getX());
        int oy = (int) Math.floor(player.getY()) - 1;
        int baseZ = (int) Math.floor(player.getZ()) + 180;
        int spacing = 1800;

        Preset[] all = Preset.values();
        player.sendSystemMessage(Component.literal("§6[测试机场套件] 正在间隔 1800 格铺设全部 " + all.length + " 座简陋版测试机场（防五边航线互扰）..."));
        for (int i = 0; i < all.length; i++) {
            int col = i % 4;
            int row = i / 4;
            int ox = baseX + col * spacing;
            int oz = baseZ + row * spacing;
            buildAndAnnounce(player, level, all[i], ox, oy, oz);
        }
        player.sendSystemMessage(Component.literal("§a[测试机场套件] 全部 " + all.length + " 座机场已生成并注册到 sbw_autoland_airports.json！"));
        return 1;
    }

    public static int buildHellPresets(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        int baseX = (int) Math.floor(player.getX());
        int oy = (int) Math.floor(player.getY()) - 1;
        int baseZ = (int) Math.floor(player.getZ()) + 180;
        int spacing = 1800;

        Preset[] hell = {Preset.BOWTIE, Preset.LABYRINTH, Preset.CHAOS, Preset.COMB, Preset.PHANTOM,
                Preset.CIRCUS, Preset.LADDER, Preset.RAZOR};
        player.sendSystemMessage(Component.literal("§c[红队地狱测试套件] 正在间隔 1800 格铺设 5 座专治无敌的极限对抗机场..."));
        for (int i = 0; i < hell.length; i++) {
            int col = i % 3;
            int row = i / 3;
            buildAndAnnounce(player, level, hell[i], baseX + col * spacing, oy, baseZ + row * spacing);
        }
        player.sendSystemMessage(Component.literal("§c[红队地狱测试套件] 全部 5 座地狱场已就绪，祝你的调度器好运！"));
        return 1;
    }

    private static int buildAndAnnounce(ServerPlayer player, ServerLevel level, Preset preset, int ox, int oy, int oz) {
        PresetSpec spec = createPresetSpec(preset, ox, oy, oz);
        paintSpec(level, spec, oy);
        AirportConfig.putOrReplaceAirport(spec.airport());
        int spawned = spawnFleet(level, spec);

        if (!player.isHolding(ModItems.TACTICAL_STRIKE_MAP.get())) {
            player.addItem(new ItemStack(ModItems.TACTICAL_STRIKE_MAP.get()));
        }

        player.sendSystemMessage(Component.literal(String.format(
                "§a[%s] §f已生成 %d 条跑道 / %d 个机位 / 刷出 %d 架战机！ §e/tp %d %d %d",
                preset.displayName, spec.airport().runways().size(), spec.stands().size(), spawned,
                ox + 120, oy + 65, oz)));
        player.sendSystemMessage(Component.literal("  §7" + preset.summary));
        return 1;
    }

    // =========================================================================
    // Pure geometry & airport spec builders (unit-testable without MC server!)
    // =========================================================================

    public static PresetSpec createPresetSpec(Preset preset, int ox, int oy, int oz) {
        return switch (preset) {
            case DUAL -> buildDualSpec(ox, oy, oz);
            case TRIPLE -> buildTripleSpec(ox, oy, oz);
            case CROSS -> buildCrossSpec(ox, oy, oz);
            case VEE -> buildVeeSpec(ox, oy, oz);
            case SCISSORS -> buildScissorsSpec(ox, oy, oz);
            case EXTREME -> buildExtremeSpec(ox, oy, oz);
            case CROSSING -> buildCrossingSpec(ox, oy, oz);
            case BOWTIE -> buildBowtieSpec(ox, oy, oz);
            case LABYRINTH -> buildLabyrinthSpec(ox, oy, oz);
            case CHAOS -> buildChaosSpec(ox, oy, oz);
            case COMB -> buildCombSpec(ox, oy, oz);
            case PHANTOM -> buildPhantomSpec(ox, oy, oz);
            case CIRCUS -> buildCircusSpec(ox, oy, oz);
            case LADDER -> buildLadderSpec(ox, oy, oz);
            case RAZOR -> buildRazorSpec(ox, oy, oz);
        };
    }

    /** Preset 1: Asymmetric Dual-Runway (420m heavy + 340m light) with 10 South + 4 West + 3 Central Heavy stands. */
    private static PresetSpec buildDualSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        int rwNZ = oz - 120;
        int rwSZ = oz + 120;
        int twyNZ = oz - 70;
        int twySZ = oz + 70;

        AirportConfig.Airport.Runway rwN = makeEWRunway("RW-N", ox, ox + 450, rwNZ, y, 420.0, true, true, 1);
        AirportConfig.Airport.Runway rwS = makeEWRunway("RW-S", ox + 40, ox + 410, rwSZ, y, 340.0, false, true, -1);

        List<double[]> segs = new ArrayList<>();
        // North & South parallel taxiways + Central spine
        segs.add(seg(ox - 10, twyNZ, ox + 460, twyNZ));
        segs.add(seg(ox - 10, twySZ, ox + 460, twySZ));
        segs.add(seg(ox, oz, ox + 450, oz));
        // West & East cross-connectors
        segs.add(seg(ox, rwNZ, ox, twySZ));
        segs.add(seg(ox + 450, rwNZ, ox + 450, twySZ));
        segs.add(seg(ox + 40, twySZ, ox + 40, rwSZ));
        segs.add(seg(ox + 410, twySZ, ox + 410, rwSZ));
        // 45-deg RETs (East->West landing)
        segs.add(seg(ox + 230, rwNZ, ox + 180, twyNZ));
        segs.add(seg(ox + 190, rwSZ, ox + 140, twySZ));

        List<StandSpec> stands = new ArrayList<>();
        // 10 South stands in a row (testing 1..3 near, 4..5 split, 10x 6:4 + far-first)
        for (int i = 0; i < 10; i++) {
            int sx = ox + 55 + i * 38;
            stands.add(makeStand(String.format(Locale.ROOT, "S-%02d", i + 1),
                    sx, oz + 40, sx, twySZ, 0.0f, "RW-S", StandRole.LIGHT));
        }
        // 4 West offset stands facing East (-90 yaw) into West trunk X=ox
        int[] wZs = {oz - 45, oz - 15, oz + 15, oz + 45};
        for (int i = 0; i < wZs.length; i++) {
            stands.add(makeStand(String.format(Locale.ROOT, "W-%02d", i + 1),
                    ox - 30, wZs[i], ox, wZs[i], -90.0f, null, StandRole.LIGHT));
        }
        // 3 Central Heavy stands facing North (180 yaw) directly onto TWY-N
        int[] hXs = {ox + 120, ox + 225, ox + 330};
        for (int i = 0; i < hXs.length; i++) {
            stands.add(makeStand(String.format(Locale.ROOT, "H-%02d", i + 1),
                    hXs[i], oz - 35, hXs[i], twyNZ, 180.0f, "RW-N", StandRole.HEAVY));
        }

        AirportConfig.Airport ap = assembleAirport(Preset.DUAL, rwN, List.of(rwN, rwS), stands, segs);
        return new PresetSpec(Preset.DUAL, ap, stands, new double[0][], ox, oy, oz);
    }

    /** Preset 2: Triple-Runway Star (2 E-W + 1 N-S) with 4-quadrant + back-to-back center island stands. */
    private static PresetSpec buildTripleSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        int rwNZ = oz - 140;
        int rwMZ = oz + 140;
        int rwEX = ox + 550;
        int twyNZ = oz - 90;
        int twySZ = oz + 90;
        int twyEX = ox + 500;

        AirportConfig.Airport.Runway rwN = makeEWRunway("RW-N", ox, ox + 490, rwNZ, y, 460.0, true, true, 1);
        AirportConfig.Airport.Runway rwM = makeEWRunway("RW-M", ox, ox + 370, rwMZ, y, 340.0, false, true, -1);
        AirportConfig.Airport.Runway rwE = makeNSRunway("RW-E", rwEX, oz - 160, oz + 190, y, 320.0, false, true, 1);

        List<double[]> segs = new ArrayList<>();
        // Parallel taxiways
        segs.add(seg(ox - 10, twyNZ, twyEX + 10, twyNZ));
        segs.add(seg(ox - 10, twySZ, twyEX + 10, twySZ));
        segs.add(seg(twyEX, oz - 165, twyEX, oz + 195));
        // West & Mid spines + Center E-W avenue
        segs.add(seg(ox, rwNZ, ox, rwMZ));
        segs.add(seg(ox + 250, twyNZ, ox + 250, twySZ));
        segs.add(seg(ox, oz, twyEX, oz));
        // Runway end connectors
        segs.add(seg(ox + 490, rwNZ, ox + 490, twyNZ));
        segs.add(seg(ox + 370, rwMZ, ox + 370, twySZ));
        segs.add(seg(twyEX, oz - 160, rwEX, oz - 160));
        segs.add(seg(twyEX, oz + 190, rwEX, oz + 190));
        // 45-deg RETs for all 3 runways
        segs.add(seg(ox + 260, rwNZ, ox + 210, twyNZ));
        segs.add(seg(ox + 150, rwMZ, ox + 100, twySZ));
        segs.add(seg(rwEX, oz - 10, twyEX, oz - 60)); // South->North landing exit to West

        List<StandSpec> stands = new ArrayList<>();
        // NW: 3 Heavy stands facing North onto twyNZ
        for (int i = 0; i < 3; i++) {
            int sx = ox + 55 + i * 65;
            stands.add(makeStand(String.format(Locale.ROOT, "NW-H%d", i + 1),
                    sx, oz - 52, sx, twyNZ, 180.0f, "RW-N", StandRole.HEAVY));
        }
        // NE: 4 Light stands facing East (-90) onto twyEX (feeding N-S RW-E)
        int[] neZs = {oz - 60, oz - 25, oz + 25, oz + 60};
        for (int i = 0; i < neZs.length; i++) {
            stands.add(makeStand(String.format(Locale.ROOT, "NE-%02d", i + 1),
                    twyEX - 32, neZs[i], twyEX, neZs[i], -90.0f, "RW-E", StandRole.LIGHT));
        }
        // SW: 4 Light stands facing South (0) onto twySZ
        for (int i = 0; i < 4; i++) {
            int sx = ox + 45 + i * 50;
            stands.add(makeStand(String.format(Locale.ROOT, "SW-%02d", i + 1),
                    sx, oz + 58, sx, twySZ, 0.0f, "RW-M", StandRole.LIGHT));
        }
        // Center island back-to-back 4 stands (2 North-facing + 2 South-facing onto Z=oz)
        int[] midXs = {ox + 305, ox + 360};
        for (int i = 0; i < midXs.length; i++) {
            stands.add(makeStand("MID-N" + (i + 1), midXs[i], oz - 30, midXs[i], oz, 0.0f, null, StandRole.LIGHT));
            stands.add(makeStand("MID-S" + (i + 1), midXs[i], oz + 30, midXs[i], oz, 180.0f, null, StandRole.LIGHT));
        }

        AirportConfig.Airport ap = assembleAirport(Preset.TRIPLE, rwN, List.of(rwN, rwM, rwE), stands, segs);
        return new PresetSpec(Preset.TRIPLE, ap, stands, new double[0][], ox, oy, oz);
    }

    /** Preset 3: Orthogonal Crossing Dual Runways + 2 narrow single-lane civilian terminal piers. */
    private static PresetSpec buildCrossSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        int ewStart = ox - 180, ewEnd = ox + 210;
        int nsStart = oz - 180, nsEnd = oz + 210;
        int ringN = oz - 220, ringS = oz + 250;

        AirportConfig.Airport.Runway rwEW = makeEWRunway("RW-EW", ewStart, ewEnd, oz, y, 360.0, true, true, 1);
        AirportConfig.Airport.Runway rwNS = makeNSRunway("RW-NS", ox, nsStart, nsEnd, y, 360.0, true, true, 1);

        List<double[]> segs = new ArrayList<>();
        // Outer perimeter taxiway ring connecting all 4 thresholds cleanly
        segs.add(seg(ewStart, ringN, ewEnd, ringN));
        segs.add(seg(ewStart, ringS, ewEnd, ringS));
        segs.add(seg(ewStart, ringN, ewStart, ringS));
        segs.add(seg(ewEnd, ringN, ewEnd, ringS));
        // N-S runway end connectors to outer ring
        segs.add(seg(ox, ringN, ox, nsStart));
        segs.add(seg(ox, nsEnd, ox, ringS));
        // Pier A (NW narrow single-lane corridor, no bypass!)
        int pierAZ = oz - 110;
        segs.add(seg(ewStart, pierAZ, ox - 55, pierAZ));
        // Pier B (SE narrow single-lane corridor, no bypass!)
        int pierBZ = oz + 110;
        segs.add(seg(ox + 55, pierBZ, ewEnd, pierBZ));

        List<StandSpec> stands = new ArrayList<>();
        // Pier A: 6 fishbone double-sided stands (3 North side facing South, 3 South side facing North)
        for (int i = 0; i < 3; i++) {
            int sx = ewStart + 35 + i * 38;
            stands.add(makeStand(String.format(Locale.ROOT, "PA-N%d", i + 1),
                    sx, pierAZ - 28, sx, pierAZ, 0.0f, null, StandRole.LIGHT));
            stands.add(makeStand(String.format(Locale.ROOT, "PA-S%d", i + 1),
                    sx, pierAZ + 28, sx, pierAZ, 180.0f, null, StandRole.LIGHT));
        }
        // Pier B: 6 fishbone double-sided stands
        for (int i = 0; i < 3; i++) {
            int sx = ewEnd - 35 - i * 38;
            stands.add(makeStand(String.format(Locale.ROOT, "PB-N%d", i + 1),
                    sx, pierBZ - 28, sx, pierBZ, 0.0f, null, StandRole.LIGHT));
            stands.add(makeStand(String.format(Locale.ROOT, "PB-S%d", i + 1),
                    sx, pierBZ + 28, sx, pierBZ, 180.0f, null, StandRole.LIGHT));
        }

        AirportConfig.Airport ap = assembleAirport(Preset.CROSS, rwEW, List.of(rwEW, rwNS), stands, segs);
        return new PresetSpec(Preset.CROSS, ap, stands, new double[0][], ox, oy, oz);
    }

    /** Preset 4: V-Converging Runways (threshold gap 26.9m < 30m) + Blind-End Backtrack Runway + U-loop apron. */
    private static PresetSpec buildVeeSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        // RW-W west end (ox+20, oz) vs RW-S north end (ox, oz+18): distance = hypot(20, 18) = 26.9m < 30m!
        AirportConfig.Airport.Runway rwW = makeEWRunway("RW-W", ox + 20, ox + 390, oz, y, 340.0, true, true, 1);
        AirportConfig.Airport.Runway rwS = makeNSRunway("RW-S", ox, oz + 18, oz + 388, y, 340.0, true, true, 1);
        // Single-end blind runway (only West end connected at X=ox+60, East end dead-end, NO parallel taxiway!)
        AirportConfig.Airport.Runway rwBlind = makeEWRunway("RW-BLIND", ox + 60, ox + 340, oz - 100, y, 280.0, false, false, 1);

        List<double[]> segs = new ArrayList<>();
        // Inner L-connectors
        segs.add(seg(ox + 60, oz - 100, ox + 60, oz + 388));
        segs.add(seg(ox + 60, oz + 60, ox + 390, oz + 60));
        // Runway threshold connectors
        segs.add(seg(ox + 20, oz, ox + 20, oz + 60));
        segs.add(seg(ox + 20, oz + 60, ox + 60, oz + 60));
        segs.add(seg(ox + 390, oz, ox + 390, oz + 60));
        segs.add(seg(ox, oz + 18, ox + 60, oz + 18));
        segs.add(seg(ox, oz + 388, ox + 60, oz + 388));
        // Outer U-shaped apron loop
        segs.add(seg(ox + 220, oz + 60, ox + 220, oz + 310));
        segs.add(seg(ox + 60, oz + 310, ox + 220, oz + 310));

        List<StandSpec> stands = new ArrayList<>();
        // 4 stands on East arm of U-loop facing West (90 yaw)
        for (int i = 0; i < 4; i++) {
            int sz = oz + 105 + i * 52;
            stands.add(makeStand(String.format(Locale.ROOT, "UE-%02d", i + 1),
                    ox + 250, sz, ox + 220, sz, 90.0f, null, StandRole.LIGHT));
        }
        // 3 stands on South arm of U-loop facing North (180 yaw)
        for (int i = 0; i < 3; i++) {
            int sx = ox + 95 + i * 45;
            stands.add(makeStand(String.format(Locale.ROOT, "US-%02d", i + 1),
                    sx, oz + 340, sx, oz + 310, 180.0f, null, StandRole.LIGHT));
        }
        // 3 stands on North inner lane facing North (180)
        for (int i = 0; i < 3; i++) {
            int sx = ox + 260 + i * 42;
            stands.add(makeStand(String.format(Locale.ROOT, "UN-%02d", i + 1),
                    sx, oz + 92, sx, oz + 60, 180.0f, null, StandRole.LIGHT));
        }
        // 2 isolated stands near blind-end runway entrance facing East (-90)
        stands.add(makeStand("BL-01", ox + 28, oz - 100, ox + 60, oz - 100, -90.0f, "RW-BLIND", StandRole.LIGHT));
        stands.add(makeStand("BL-02", ox + 28, oz - 62, ox + 60, oz - 62, -90.0f, "RW-BLIND", StandRole.LIGHT));

        AirportConfig.Airport ap = assembleAirport(Preset.VEE, rwW, List.of(rwW, rwS, rwBlind), stands, segs);
        return new PresetSpec(Preset.VEE, ap, stands, new double[0][], ox, oy, oz);
    }

    /** Preset 5: East-Coast Style Scissors Trap + Dedicated West Outer Return Loop. */
    private static PresetSpec buildScissorsSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        int rwNZ = oz - 130;
        int rwSZ = oz + 130;
        int twyNZ = oz - 80;
        int twySZ = oz + 80;
        int eastX = ox + 440;
        int outerX = ox - 70;

        AirportConfig.Airport.Runway rwN = makeEWRunway("RW-N", ox, eastX, rwNZ, y, 410.0, true, true, 1);
        AirportConfig.Airport.Runway rwS = makeEWRunway("RW-S", ox + 35, ox + 405, rwSZ, y, 340.0, false, true, -1);

        List<double[]> segs = new ArrayList<>();
        // Parallel taxiways
        segs.add(seg(ox - 10, twyNZ, eastX + 10, twyNZ));
        segs.add(seg(ox - 10, twySZ, eastX + 10, twySZ));
        // West & East trunks (classic scissors conflict corridors!)
        segs.add(seg(ox, rwNZ, ox, twySZ));
        segs.add(seg(eastX, rwNZ, eastX, twySZ));
        segs.add(seg(ox + 35, twySZ, ox + 35, rwSZ));
        segs.add(seg(ox + 405, twySZ, ox + 405, rwSZ));
        // West Outer Return Loop (returnWeight < 1 physical isolation)
        double[][] returnLoop = {
                seg(outerX, twyNZ, ox, twyNZ),
                seg(outerX, twyNZ, outerX, twySZ),
                seg(outerX, twySZ, ox, twySZ)
        };
        for (double[] rSeg : returnLoop) segs.add(rSeg);
        // 45-deg RETs
        segs.add(seg(ox + 220, rwNZ, ox + 170, twyNZ));
        segs.add(seg(ox + 185, rwSZ, ox + 135, twySZ));

        List<StandSpec> stands = new ArrayList<>();
        // West wing: 6 stands feeding West trunk X=ox (East-facing -90)
        for (int i = 0; i < 6; i++) {
            int sz = oz - 58 + i * 23;
            stands.add(makeStand(String.format(Locale.ROOT, "HAS-W%d", i + 1),
                    ox - 34, sz, ox, sz, -90.0f, null, StandRole.LIGHT));
        }
        // South wing: 6 stands feeding South taxiway Z=twySZ (South-facing 0)
        for (int i = 0; i < 6; i++) {
            int sx = ox + 75 + i * 56;
            stands.add(makeStand(String.format(Locale.ROOT, "SQH-%02d", i + 1),
                    sx, oz + 48, sx, twySZ, 0.0f, "RW-S", StandRole.LIGHT));
        }
        // East wing: 4 stands feeding East trunk X=eastX (West-facing 90)
        for (int i = 0; i < 4; i++) {
            int sz = oz - 45 + i * 30;
            stands.add(makeStand(String.format(Locale.ROOT, "HAS-E%d", i + 1),
                    eastX + 34, sz, eastX, sz, 90.0f, null, StandRole.LIGHT));
        }
        // Center: 2 Heavy stands facing North onto twyNZ
        stands.add(makeStand("H-01", ox + 160, oz - 42, ox + 160, twyNZ, 180.0f, "RW-N", StandRole.HEAVY));
        stands.add(makeStand("H-02", ox + 280, oz - 42, ox + 280, twyNZ, 180.0f, "RW-N", StandRole.HEAVY));

        AirportConfig.Airport ap = assembleAirport(Preset.SCISSORS, rwN, List.of(rwN, rwS), stands, segs);
        ap.returnLoopSegments = returnLoop;
        return new PresetSpec(Preset.SCISSORS, ap, stands, returnLoop, ox, oy, oz);
    }

    /**
     * Preset 6 (EXTREME): Adversarial stress-test airport engineered to trigger every edge case,
     * degradation tier, conflict lock, dead-end inversion, and real damaged/low-fuel MAYDAY preemption.
     */
    private static PresetSpec buildExtremeSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;

        // 1. Tier-1 BANNED short trap (130m < 150m light min!) placed RIGHT NEXT to the apron!
        AirportConfig.Airport.Runway rwBan = makeEWRunway("RW-BAN-130", ox + 40, ox + 170, oz + 55, y, 130.0, false, false, -1);
        // 2. Tier-2 Conservative short blind-end runway (185m: ping-pong OFF, heavy banned, high-decel brake)
        AirportConfig.Airport.Runway rwShort = makeEWRunway("RW-SHORT-185", ox + 40, ox + 225, oz + 125, y, 185.0, false, false, -1);
        // 3 & 4. Orthogonal crossing pair (340m EW x 340m NS intersecting at (ox+200, oz-60))
        AirportConfig.Airport.Runway rwXEW = makeEWRunway("RW-X-EW", ox + 40, ox + 410, oz - 60, y, 340.0, false, true, 1);
        AirportConfig.Airport.Runway rwXNS = makeNSRunway("RW-X-NS", ox + 200, oz - 210, oz + 160, y, 340.0, false, true, 1);
        // 5. Tier-4 Super-long heavy runway (620m, far north — ONLY legal runway for heavy aircraft, clamps roll dist!)
        AirportConfig.Airport.Runway rwSuper = makeEWRunway("RW-SUPER-620", ox - 60, ox + 590, oz - 270, y, 620.0, true, true, 1);

        List<double[]> segs = new ArrayList<>();
        // Central spine X = ox + 40 linking all runways (south to north)
        segs.add(seg(ox + 40, oz - 270, ox + 40, oz + 125));
        // North parallel taxiway for RW-SUPER-620 at Z = oz - 220
        segs.add(seg(ox - 60, oz - 220, ox + 590, oz - 220));
        segs.add(seg(ox - 60, oz - 270, ox - 60, oz - 220));
        segs.add(seg(ox + 590, oz - 270, ox + 590, oz - 220));
        // 45-deg RET for RW-SUPER-620 (mid-runway early exit!)
        segs.add(seg(ox + 300, oz - 270, ox + 250, oz - 220));
        // Connectors for RW-X-EW east end & RW-X-NS both ends
        segs.add(seg(ox + 410, oz - 220, ox + 410, oz - 60));
        segs.add(seg(ox + 200, oz - 220, ox + 200, oz - 210));
        segs.add(seg(ox + 40, oz + 160, ox + 200, oz + 160));
        // HELL DEAD-END SINGLE-LANE CORRIDOR (150m long, zero bypass!) extending West from (ox+40, oz)
        segs.add(seg(ox - 110, oz, ox + 40, oz));
        // Emergency MAYDAY spur off the south-west trunk
        segs.add(seg(ox - 30, oz + 90, ox + 40, oz + 90));

        List<StandSpec> stands = new ArrayList<>();
        // Deep inside the dead-end corridor: 2 HEAVY jets trapped behind 6 light jets!
        stands.add(makeStand("DEEP-H1", ox - 105, oz - 34, ox - 105, oz, 0.0f, "RW-SUPER-620", StandRole.HEAVY));
        stands.add(makeStand("DEEP-H2", ox - 70, oz + 34, ox - 70, oz, 180.0f, "RW-SUPER-620", StandRole.HEAVY));
        // Outer half of the same dead-end corridor: 6 light jets blocking the exit!
        for (int i = 0; i < 3; i++) {
            int sx = ox - 38 + i * 26;
            stands.add(makeStand("TRAP-N" + (i + 1), sx, oz - 26, sx, oz, 0.0f, null, StandRole.LIGHT));
            stands.add(makeStand("TRAP-S" + (i + 1), sx, oz + 26, sx, oz, 180.0f, null, StandRole.LIGHT));
        }
        // 4 Real MAYDAY emergency stands (2 battle-damaged <30% HP + 2 critically low-fuel <15% energy)
        stands.add(makeStand("DMG-01", ox - 28, oz + 62, ox - 28, oz + 90, 0.0f, null, StandRole.MAYDAY_DAMAGED));
        stands.add(makeStand("DMG-02", ox - 4, oz + 62, ox - 4, oz + 90, 0.0f, null, StandRole.MAYDAY_DAMAGED));
        stands.add(makeStand("LOW-01", ox - 28, oz + 118, ox - 28, oz + 90, 180.0f, null, StandRole.MAYDAY_LOW_FUEL));
        stands.add(makeStand("LOW-02", ox - 4, oz + 118, ox - 4, oz + 90, 180.0f, null, StandRole.MAYDAY_LOW_FUEL));

        AirportConfig.Airport ap = assembleAirport(Preset.EXTREME, rwXEW,
                List.of(rwBan, rwShort, rwXEW, rwXNS, rwSuper), stands, segs);
        return new PresetSpec(Preset.EXTREME, ap, stands, new double[0][], ox, oy, oz);
    }

    /**
     * Preset 7 (CROSSING): Classic Civil Aviation One-Sided Closely-Spaced Parallel Runways (<200m gap)
     * with mid-runway active Runway Crossing + East End-Around Taxiway comparison.
     */
    private static PresetSpec buildCrossingSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        int rwInZ = oz;
        int rwOutZ = oz - 120; // 120m spacing (<200m closely-spaced parallel runways!)
        int midTwyZ = oz - 60; // Center island taxiway squeezed between both runways
        int southTwyZ = oz + 50;
        int rearTwyZ = oz + 105;

        // Inner runway (340m light-only, pattern turns South) + Outer runway (420m heavy-allowed, pattern turns North)
        AirportConfig.Airport.Runway rwIn = makeEWRunway("RW-IN", ox, ox + 370, rwInZ, y, 340.0, false, true, -1);
        AirportConfig.Airport.Runway rwOut = makeEWRunway("RW-OUT", ox, ox + 450, rwOutZ, y, 420.0, true, true, 1);

        List<double[]> segs = new ArrayList<>();
        // South main apron taxiway, rear heavy apron lane, and narrow center-island taxiway
        segs.add(seg(ox - 10, southTwyZ, ox + 460, southTwyZ));
        segs.add(seg(ox, rearTwyZ, ox + 450, rearTwyZ));
        segs.add(seg(ox - 10, midTwyZ, ox + 460, midTwyZ));
        // West threshold crossing connector (crosses RW-IN west end -> RW-OUT west end)
        segs.add(seg(ox, rwOutZ, ox, rearTwyZ));
        // Mid-runway ACTIVE RUNWAY CROSSING straight across RW-IN belly at X=ox+210!
        segs.add(seg(ox + 210, midTwyZ, ox + 210, rearTwyZ));
        // RW-IN east end connector
        segs.add(seg(ox + 370, rwInZ, ox + 370, southTwyZ));
        // East End-Around Taxiway (bypasses RW-IN east end completely -> RW-OUT east end!)
        segs.add(seg(ox + 450, rwOutZ, ox + 450, rearTwyZ));
        // 45-deg RETs (East->West landing)
        segs.add(seg(ox + 150, rwInZ, ox + 100, southTwyZ));
        segs.add(seg(ox + 230, rwOutZ, ox + 170, midTwyZ));

        List<StandSpec> stands = new ArrayList<>();
        // All 14 stands strictly on the SOUTH side of both runways!
        // Front row: 10 light stands facing North (180 yaw) onto southTwyZ
        for (int i = 0; i < 10; i++) {
            int sx = ox + 28 + i * 38;
            if (Math.abs(sx - (ox + 210)) < 14) sx += 14; // keep clear of mid-crossing trunk
            stands.add(makeStand(String.format(Locale.ROOT, "T-%02d", i + 1),
                    sx, oz + 80, sx, southTwyZ, 180.0f, "RW-IN", StandRole.LIGHT));
        }
        // Rear row: 4 heavy stands facing North (180 yaw) onto rearTwyZ -> forced to cross RW-IN or go End-Around to RW-OUT!
        int[] heavyXs = {ox + 70, ox + 155, ox + 285, ox + 380};
        for (int i = 0; i < heavyXs.length; i++) {
            stands.add(makeStand(String.format(Locale.ROOT, "H-%02d", i + 1),
                    heavyXs[i], oz + 140, heavyXs[i], rearTwyZ, 180.0f, "RW-OUT", StandRole.HEAVY));
        }

        AirportConfig.Airport ap = assembleAirport(Preset.CROSSING, rwIn, List.of(rwIn, rwOut), stands, segs);
        return new PresetSpec(Preset.CROSSING, ap, stands, new double[0][], ox, oy, oz);
    }

    /**
     * Hell 8 (BOWTIE): 140m single-lane graph-bridge bottleneck forcing West-heavy & East-light
     * opposing flows head-on + 3-runway transitive conflict closure (A x B, B x C, A~C 22m).
     */
    private static PresetSpec buildBowtieSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        // West island: 3 tightly-coupled runways forming a transitive conflict closure!
        AirportConfig.Airport.Runway rwA = makeEWRunway("RW-A", ox - 460, ox - 90, oz - 120, y, 340.0, false, true, 1);
        AirportConfig.Airport.Runway rwC = makeEWRunway("RW-C", ox - 460, ox - 90, oz - 98, y, 340.0, false, true, 1); // 22m < 30m from RW-A!
        AirportConfig.Airport.Runway rwB = makeNSRunway("RW-B", ox - 280, oz - 240, oz + 130, y, 340.0, false, true, 1); // crosses both A & C!
        // East island: heavy-only runway (only reachable from West island via the 140m single-lane bridge!)
        AirportConfig.Airport.Runway rwHeavy = makeEWRunway("RW-HEAVY", ox + 100, ox + 550, oz - 100, y, 420.0, true, true, 1);

        List<double[]> segs = new ArrayList<>();
        // THE SINGLE-LANE 140m BRIDGE (only graph edge connecting West island and East island!)
        segs.add(seg(ox - 70, oz + 90, ox + 70, oz + 90));

        // West island network
        segs.add(seg(ox - 460, oz - 160, ox - 90, oz - 160)); // North bypass above RW-A
        segs.add(seg(ox - 460, oz - 160, ox - 460, oz + 140));
        segs.add(seg(ox - 90, oz - 160, ox - 90, oz + 140));
        segs.add(seg(ox - 460, oz + 140, ox - 70, oz + 140));
        segs.add(seg(ox - 70, oz + 90, ox - 70, oz + 140));
        segs.add(seg(ox - 280, oz - 240, ox - 280, oz - 160)); // RW-B north
        segs.add(seg(ox - 280, oz + 130, ox - 280, oz + 140)); // RW-B south

        // East island network
        segs.add(seg(ox + 70, oz - 45, ox + 550, oz - 45));
        segs.add(seg(ox + 70, oz - 45, ox + 70, oz + 140));
        segs.add(seg(ox + 100, oz - 100, ox + 100, oz - 45));
        segs.add(seg(ox + 550, oz - 100, ox + 550, oz - 45));
        segs.add(seg(ox + 70, oz + 140, ox + 290, oz + 140));

        List<StandSpec> stands = new ArrayList<>();
        // West island: 3 HEAVY stands (MUST cross bridge East to RW-HEAVY!) + 4 light + 1 low-fuel MAYDAY
        for (int i = 0; i < 3; i++) {
            int sx = ox - 410 + i * 55;
            stands.add(makeStand("WH-" + (i + 1), sx, oz + 176, sx, oz + 140, 180.0f, "RW-HEAVY", StandRole.HEAVY));
        }
        for (int i = 0; i < 4; i++) {
            int sx = ox - 235 + i * 38;
            stands.add(makeStand("WL-" + (i + 1), sx, oz + 170, sx, oz + 140, 180.0f, "RW-HEAVY", StandRole.LIGHT));
        }
        stands.add(makeStand("W-LOW", ox - 115, oz + 110, ox - 90, oz + 110, -90.0f, null, StandRole.MAYDAY_LOW_FUEL));

        // East island: 7 light + 1 damaged MAYDAY (assigned West runways -> MUST cross bridge West!)
        for (int i = 0; i < 7; i++) {
            int sx = ox + 100 + i * 30;
            stands.add(makeStand("EL-" + (i + 1), sx, oz + 170, sx, oz + 140, 180.0f, "RW-A", StandRole.LIGHT));
        }
        stands.add(makeStand("E-DMG", ox + 105, oz + 25, ox + 70, oz + 25, 90.0f, "RW-B", StandRole.MAYDAY_DAMAGED));

        AirportConfig.Airport ap = assembleAirport(Preset.BOWTIE, rwA,
                List.of(rwA, rwB, rwC, rwHeavy), stands, segs);
        return new PresetSpec(Preset.BOWTIE, ap, stands, new double[0][], ox, oy, oz);
    }

    /**
     * Hell 9 (LABYRINTH): Extreme Euclidean-vs-Graph inversion (RW-TRAP is 32m straight-line away
     * but requires a 680m S-curve labyrinth taxi; RW-FAST is 210m away via a straight expressway).
     */
    private static PresetSpec buildLabyrinthSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        AirportConfig.Airport.Runway rwTrap = makeEWRunway("RW-TRAP", ox, ox + 370, oz, y, 340.0, false, true, 1);
        AirportConfig.Airport.Runway rwFast = makeEWRunway("RW-FAST", ox, ox + 390, oz + 250, y, 360.0, true, true, -1);

        List<double[]> segs = new ArrayList<>();
        // Apron main lane Z = oz + 70
        segs.add(seg(ox, oz + 70, ox + 390, oz + 70));
        // Direct straight expressways South to RW-FAST (only 180m!)
        segs.add(seg(ox, oz + 70, ox, oz + 250));
        segs.add(seg(ox + 390, oz + 70, ox + 390, oz + 250));
        segs.add(seg(ox, oz + 200, ox + 390, oz + 200));
        // 45-deg RET for RW-FAST
        segs.add(seg(ox + 170, oz + 250, ox + 120, oz + 200));

        // Giant S-curve hairpin labyrinth to reach RW-TRAP (no direct north link!)
        segs.add(seg(ox + 390, oz + 70, ox + 510, oz + 70));
        segs.add(seg(ox + 510, oz + 70, ox + 510, oz - 120));
        segs.add(seg(ox + 430, oz - 120, ox + 510, oz - 120));
        segs.add(seg(ox + 430, oz - 120, ox + 430, oz - 45));
        segs.add(seg(ox, oz - 45, ox + 430, oz - 45));
        segs.add(seg(ox, oz - 45, ox, oz));
        segs.add(seg(ox + 370, oz - 45, ox + 370, oz));

        List<StandSpec> stands = new ArrayList<>();
        // 10 light stands parked at Z = oz + 32 (only 32m straight-line from RW-TRAP!) facing South to Z = oz + 70
        for (int i = 0; i < 10; i++) {
            int sx = ox + 30 + i * 36;
            stands.add(makeStand(String.format(Locale.ROOT, "MZ-%02d", i + 1),
                    sx, oz + 32, sx, oz + 70, 0.0f, null, StandRole.LIGHT));
        }
        // 2 heavy stands on south side of apron lane
        stands.add(makeStand("MZ-H1", ox + 120, oz + 106, ox + 120, oz + 70, 180.0f, "RW-FAST", StandRole.HEAVY));
        stands.add(makeStand("MZ-H2", ox + 260, oz + 106, ox + 260, oz + 70, 180.0f, "RW-FAST", StandRole.HEAVY));

        AirportConfig.Airport ap = assembleAirport(Preset.LABYRINTH, rwFast,
                List.of(rwTrap, rwFast), stands, segs);
        return new PresetSpec(Preset.LABYRINTH, ap, stands, new double[0][], ox, oy, oz);
    }

    /**
     * Hell 10 (CHAOS): 6 simultaneous real MAYDAY aircraft (3 damaged + 3 low-fuel) storming the field,
     * paired with razor-thin threshold minefield runways: 145m (<150), 259m (<260), 340m, 555m (>550).
     */
    private static PresetSpec buildChaosSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        // Razor-thin boundary minefield: 145m (5m below Tier-1 ban), 259m (1m below Tier-3 ping-pong!), 340m, 555m (5m above Tier-4!)
        AirportConfig.Airport.Runway rwMicro = makeEWRunway("RW-MICRO-145", ox, ox + 145, oz + 50, y, 145.0, false, false, -1);
        AirportConfig.Airport.Runway rwEdge = makeEWRunway("RW-EDGE-259", ox, ox + 259, oz + 120, y, 259.0, false, true, -1);
        AirportConfig.Airport.Runway rwMain = makeEWRunway("RW-MAIN-340", ox, ox + 370, oz - 70, y, 340.0, false, true, 1);
        AirportConfig.Airport.Runway rwSuper = makeEWRunway("RW-SUPER-555", ox, ox + 585, oz - 230, y, 555.0, true, true, 1);

        List<double[]> segs = new ArrayList<>();
        segs.add(seg(ox, oz - 230, ox, oz + 120));
        segs.add(seg(ox, oz - 180, ox + 585, oz - 180));
        segs.add(seg(ox + 585, oz - 230, ox + 585, oz - 180));
        segs.add(seg(ox, oz - 20, ox + 370, oz - 20));
        segs.add(seg(ox + 370, oz - 70, ox + 370, oz - 20));
        segs.add(seg(ox, oz + 85, ox + 259, oz + 85));
        segs.add(seg(ox + 259, oz + 85, ox + 259, oz + 120));
        // 45-deg RETs on RW-MAIN and RW-SUPER
        segs.add(seg(ox + 150, oz - 70, ox + 100, oz - 20));
        segs.add(seg(ox + 280, oz - 230, ox + 230, oz - 180));

        List<StandSpec> stands = new ArrayList<>();
        // 3 Battle-Damaged MAYDAY (<30% HP) + 3 Low-Fuel MAYDAY (<15% energy) = 6 concurrent MAYDAY tsunami!
        for (int i = 0; i < 3; i++) {
            int sx = ox + 40 + i * 42;
            stands.add(makeStand("DMG-0" + (i + 1), sx, oz + 12, sx, oz - 20, 180.0f, null, StandRole.MAYDAY_DAMAGED));
            stands.add(makeStand("LOW-0" + (i + 1), sx + 140, oz + 12, sx + 140, oz - 20, 180.0f, null, StandRole.MAYDAY_LOW_FUEL));
        }
        // 6 Healthy light jets on the middle apron
        for (int i = 0; i < 6; i++) {
            int sx = ox + 40 + i * 48;
            stands.add(makeStand("OK-0" + (i + 1), sx, oz - 145, sx, oz - 180, 180.0f, null, StandRole.LIGHT));
        }
        // 2 Heavy jets (only RW-SUPER-555 is legal)
        stands.add(makeStand("HVY-01", ox + 360, oz - 142, ox + 360, oz - 180, 180.0f, "RW-SUPER-555", StandRole.HEAVY));
        stands.add(makeStand("HVY-02", ox + 430, oz - 142, ox + 430, oz - 180, 180.0f, "RW-SUPER-555", StandRole.HEAVY));

        AirportConfig.Airport ap = assembleAirport(Preset.CHAOS, rwMain,
                List.of(rwMicro, rwEdge, rwMain, rwSuper), stands, segs);
        return new PresetSpec(Preset.CHAOS, ap, stands, new double[0][], ox, oy, oz);
    }

    /**
     * Hell 11 (COMB): 16 stands packed face-to-face at 22m spacing funneling into a single T-junction
     * feeding two short conservative runways (235m no-RET + 240m single-end blind backtrack).
     */
    private static PresetSpec buildCombSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        AirportConfig.Airport.Runway rwA = makeEWRunway("RW-A", ox, ox + 235, oz - 50, y, 235.0, false, true, 1);
        AirportConfig.Airport.Runway rwB = makeEWRunway("RW-B-BLIND", ox, ox + 240, oz - 130, y, 240.0, false, false, 1);

        List<double[]> segs = new ArrayList<>();
        // Single funnel trunk X = ox (ONLY exit from the entire 16-stand comb!)
        segs.add(seg(ox, oz - 130, ox, oz + 116));
        // RW-A parallel + east connector (no 45-deg RET!)
        segs.add(seg(ox, oz, ox + 235, oz));
        segs.add(seg(ox + 235, oz - 50, ox + 235, oz));
        // Two ultra-tight comb teeth lanes Z = oz + 60 and Z = oz + 116 (dead-end east!)
        segs.add(seg(ox, oz + 60, ox + 190, oz + 60));
        segs.add(seg(ox, oz + 116, ox + 190, oz + 116));

        List<StandSpec> stands = new ArrayList<>();
        // 16 ultra-dense face-to-face stands at 22m pitch!
        for (int i = 0; i < 8; i++) {
            int sx = ox + 26 + i * 22;
            stands.add(makeStand(String.format(Locale.ROOT, "C1-%02d", i + 1),
                    sx, oz + 34, sx, oz + 60, 0.0f, null, StandRole.LIGHT));
            stands.add(makeStand(String.format(Locale.ROOT, "C2-%02d", i + 1),
                    sx, oz + 88, sx, oz + 116, 0.0f, null, StandRole.LIGHT));
        }

        AirportConfig.Airport ap = assembleAirport(Preset.COMB, rwA, List.of(rwA, rwB), stands, segs);
        return new PresetSpec(Preset.COMB, ap, stands, new double[0][], ox, oy, oz);
    }

    /**
     * Hell 12 (PHANTOM): 4-runway square perimeter with all 4 corner threshold gaps = 28.3m < 30m
     * (forming a 4-cycle conflict graph where max independent set = 2: N+S or E+W)
     * + reverse-angled 135-deg fake RET trap + 16 pinwheel 4-direction mixed stands.
     */
    private static PresetSpec buildPhantomSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;
        // 4 runways forming a square perimeter; every adjacent corner pair is hypot(20, 20) = 28.28m < 30m!
        AirportConfig.Airport.Runway rwN = makeEWRunway("RW-N", ox - 180, ox + 200, oz - 200, y, 360.0, true, true, 1);
        AirportConfig.Airport.Runway rwS = makeEWRunway("RW-S", ox - 180, ox + 200, oz + 200, y, 360.0, true, true, -1);
        AirportConfig.Airport.Runway rwW = makeNSRunway("RW-W", ox - 200, oz - 180, oz + 200, y, 360.0, true, true, -1);
        AirportConfig.Airport.Runway rwE = makeNSRunway("RW-E", ox + 220, oz - 180, oz + 200, y, 360.0, true, true, 1);

        List<double[]> segs = new ArrayList<>();
        // Inner square taxiway box
        segs.add(seg(ox - 150, oz - 150, ox + 170, oz - 150));
        segs.add(seg(ox - 150, oz + 150, ox + 170, oz + 150));
        segs.add(seg(ox - 150, oz - 150, ox - 150, oz + 150));
        segs.add(seg(ox + 170, oz - 150, ox + 170, oz + 150));
        // Runway threshold connectors from inner box
        segs.add(seg(ox - 180, oz - 200, ox - 180, oz - 150));
        segs.add(seg(ox - 180, oz - 150, ox - 150, oz - 150));
        segs.add(seg(ox + 200, oz - 200, ox + 200, oz - 150));
        segs.add(seg(ox + 170, oz - 150, ox + 200, oz - 150));

        segs.add(seg(ox - 180, oz + 200, ox - 180, oz + 150));
        segs.add(seg(ox - 180, oz + 150, ox - 150, oz + 150));
        segs.add(seg(ox + 200, oz + 200, ox + 200, oz + 150));
        segs.add(seg(ox + 170, oz + 150, ox + 200, oz + 150));

        segs.add(seg(ox - 200, oz - 180, ox - 150, oz - 180));
        segs.add(seg(ox - 150, oz - 180, ox - 150, oz - 150));
        segs.add(seg(ox - 200, oz + 200, ox - 150, oz + 200));
        segs.add(seg(ox - 150, oz + 150, ox - 150, oz + 200));

        segs.add(seg(ox + 170, oz - 180, ox + 220, oz - 180));
        segs.add(seg(ox + 170, oz - 180, ox + 170, oz - 150));
        segs.add(seg(ox + 170, oz + 200, ox + 220, oz + 200));
        segs.add(seg(ox + 170, oz + 150, ox + 170, oz + 200));

        // REVERSE-ANGLED 135-deg FAKE RET TRAP on RW-N (RW-N lands East->West, this slopes East/backwards!)
        segs.add(seg(ox + 10, oz - 200, ox + 60, oz - 150));

        List<StandSpec> stands = new ArrayList<>();
        // Pinwheel 4-direction stands (4 North, 4 South, 4 West, 4 East) with Heavy + Damaged + Low-Fuel mixed!
        for (int i = 0; i < 4; i++) {
            int sx = ox - 100 + i * 68;
            StandRole nRole = (i == 0) ? StandRole.HEAVY : (i == 3 ? StandRole.MAYDAY_DAMAGED : StandRole.LIGHT);
            StandRole sRole = (i == 0) ? StandRole.HEAVY : (i == 3 ? StandRole.MAYDAY_LOW_FUEL : StandRole.LIGHT);
            stands.add(makeStand("PN-" + (i + 1), sx, oz - 114, sx, oz - 150, 180.0f, null, nRole));
            stands.add(makeStand("PS-" + (i + 1), sx, oz + 114, sx, oz + 150, 0.0f, null, sRole));

            int sz = oz - 90 + i * 60;
            StandRole wRole = (i == 0) ? StandRole.HEAVY : (i == 3 ? StandRole.MAYDAY_LOW_FUEL : StandRole.LIGHT);
            StandRole eRole = (i == 0) ? StandRole.HEAVY : (i == 3 ? StandRole.MAYDAY_DAMAGED : StandRole.LIGHT);
            stands.add(makeStand("PW-" + (i + 1), ox - 114, sz, ox - 150, sz, 90.0f, null, wRole));
            stands.add(makeStand("PE-" + (i + 1), ox + 134, sz, ox + 170, sz, -90.0f, null, eRole));
        }

        AirportConfig.Airport ap = assembleAirport(Preset.PHANTOM, rwN,
                List.of(rwN, rwS, rwW, rwE), stands, segs);
        return new PresetSpec(Preset.PHANTOM, ap, stands, new double[0][], ox, oy, oz);
    }

    /**
     * Hell 13 (CIRCUS 环流套娃): the entire apron lives INSIDE a single-lane octagon carousel.
     * Exactly one 90m spoke leaves the carousel (inner ring east edge -> outer ring east edge),
     * so the north apron stream and the south apron stream MUST merge head-on on the ring.
     * A 140m dead-end comb buries 2 HEAVY jets behind 4 LIGHT jets (corridor depth inversion),
     * and the only heavy-capable runway (RW-SOUTH 560m) sits behind the whole carousel.
     */
    private static PresetSpec buildCircusSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;

        AirportConfig.Airport.Runway rwN = makeEWRunway("RW-NORTH", ox - 60, ox + 280, oz - 300, y, 340.0, false, true, 1);
        AirportConfig.Airport.Runway rwE = makeNSRunway("RW-EAST", ox + 330, oz - 60, oz + 280, y, 340.0, false, true, -1);
        AirportConfig.Airport.Runway rwS = makeEWRunway("RW-SOUTH", ox - 60, ox + 500, oz + 330, y, 560.0, true, true, 1);

        List<double[]> segs = new ArrayList<>();
        // ---------- OUTER distribution ring (single-lane octagon) ----------
        segs.add(seg(ox - 150, oz - 210, ox + 150, oz - 210));   // N edge
        segs.add(seg(ox + 150, oz - 210, ox + 210, oz - 150));   // NE diagonal
        segs.add(seg(ox + 210, oz - 150, ox + 210, oz + 150));   // E edge
        segs.add(seg(ox + 210, oz + 150, ox + 150, oz + 210));   // SE diagonal
        segs.add(seg(ox + 150, oz + 210, ox - 150, oz + 210));   // S edge
        segs.add(seg(ox - 150, oz + 210, ox - 210, oz + 150));   // SW diagonal
        segs.add(seg(ox - 210, oz + 150, ox - 210, oz - 150));   // W edge
        segs.add(seg(ox - 210, oz - 150, ox - 150, oz - 210));   // NW diagonal

        // ---------- INNER carousel ring (single-lane octagon) ----------
        segs.add(seg(ox - 70, oz - 70, ox + 70, oz - 70));       // N edge
        segs.add(seg(ox + 70, oz - 70, ox + 120, oz - 30));      // NE diagonal
        segs.add(seg(ox + 120, oz - 30, ox + 120, oz + 30));     // E edge
        segs.add(seg(ox + 120, oz + 30, ox + 70, oz + 70));      // SE diagonal
        segs.add(seg(ox + 70, oz + 70, ox - 70, oz + 70));       // S edge
        segs.add(seg(ox - 70, oz + 70, ox - 120, oz + 30));      // SW diagonal
        segs.add(seg(ox - 120, oz + 30, ox - 120, oz - 30));     // W edge
        segs.add(seg(ox - 120, oz - 30, ox - 70, oz - 70));      // NW diagonal

        // ---------- Central apron trapped inside the carousel ----------
        segs.add(seg(ox - 70, oz, ox + 70, oz));                 // apron lane
        segs.add(seg(ox, oz - 40, ox, oz + 40));                 // apron cross
        segs.add(seg(ox, oz - 40, ox, oz - 70));                 // apron -> carousel N
        segs.add(seg(ox, oz + 40, ox, oz + 70));                 // apron -> carousel S

        // ---------- THE ONLY EXIT (90m single-lane spoke) ----------
        segs.add(seg(ox + 120, oz, ox + 210, oz));

        // ---------- Dead-end comb (heavy-behind-light inversion) ----------
        segs.add(seg(ox - 210, oz, ox - 350, oz));

        // ---------- RW-NORTH (parallel taxiway + both threshold connectors) ----------
        segs.add(seg(ox - 60, oz - 250, ox + 280, oz - 250));
        segs.add(seg(ox - 60, oz - 250, ox - 60, oz - 300));
        segs.add(seg(ox + 280, oz - 250, ox + 280, oz - 300));
        segs.add(seg(ox, oz - 210, ox, oz - 250));

        // ---------- RW-EAST ----------
        segs.add(seg(ox + 280, oz - 60, ox + 280, oz + 280));
        segs.add(seg(ox + 280, oz - 60, ox + 330, oz - 60));
        segs.add(seg(ox + 280, oz + 280, ox + 330, oz + 280));
        segs.add(seg(ox + 210, oz, ox + 280, oz));

        // ---------- RW-SOUTH (heavy / super long, only heavy-legal runway) ----------
        segs.add(seg(ox - 60, oz + 290, ox + 500, oz + 290));
        segs.add(seg(ox - 60, oz + 290, ox - 60, oz + 330));
        segs.add(seg(ox + 500, oz + 290, ox + 500, oz + 330));
        segs.add(seg(ox, oz + 210, ox, oz + 290));
        segs.add(seg(ox + 190, oz + 330, ox + 150, oz + 290));   // 45-deg forward RET

        List<StandSpec> stands = new ArrayList<>();
        int[] apronXs = {ox - 52, ox - 28, ox + 28, ox + 52};
        for (int i = 0; i < apronXs.length; i++) {
            int sx = apronXs[i];
            StandRole role = (i == 0 || i == 3) ? StandRole.HEAVY : StandRole.LIGHT;
            stands.add(makeStand("CN-" + (i + 1), sx, oz - 25, sx, oz, 0.0f, "RW-SOUTH", role));
            stands.add(makeStand("CS-" + (i + 1), sx, oz + 25, sx, oz, 180.0f, "RW-SOUTH", role));
        }
        // Comb: 4 light at the mouth, 2 MAYDAY in the middle, 2 HEAVY at the dead end
        stands.add(makeStand("CB-N1", ox - 250, oz - 26, ox - 250, oz, 0.0f, "RW-SOUTH", StandRole.LIGHT));
        stands.add(makeStand("CB-S1", ox - 250, oz + 26, ox - 250, oz, 180.0f, "RW-SOUTH", StandRole.LIGHT));
        stands.add(makeStand("CB-N2", ox - 285, oz - 26, ox - 285, oz, 0.0f, "RW-SOUTH", StandRole.LIGHT));
        stands.add(makeStand("CB-S2", ox - 285, oz + 26, ox - 285, oz, 180.0f, "RW-SOUTH", StandRole.LIGHT));
        stands.add(makeStand("CB-DMG", ox - 300, oz - 26, ox - 300, oz, 0.0f, null, StandRole.MAYDAY_DAMAGED));
        stands.add(makeStand("CB-LOW", ox - 300, oz + 26, ox - 300, oz, 180.0f, null, StandRole.MAYDAY_LOW_FUEL));
        stands.add(makeStand("CB-H1", ox - 335, oz - 26, ox - 335, oz, 0.0f, "RW-SOUTH", StandRole.HEAVY));
        stands.add(makeStand("CB-H2", ox - 335, oz + 26, ox - 335, oz, 180.0f, "RW-SOUTH", StandRole.HEAVY));

        AirportConfig.Airport ap = assembleAirport(Preset.CIRCUS, rwN, List.of(rwN, rwE, rwS), stands, segs);
        return new PresetSpec(Preset.CIRCUS, ap, stands, new double[0][], ox, oy, oz);
    }

    /**
     * Hell 14 (LADDER 梯墙刀阵): a 4-runway K4 conflict clique - two 26m-spaced parallel E-W runways
     * plus two 26m-spaced N-S runways that physically cross both - so only ONE of them may be active
     * at a time. The 26m "ladder wall" leaves a single east end-around taxiway as the only north-south
     * link, and the inner runway's thresholds can only be reached by crossing the outer runway body.
     * RW-S1 is the ONLY heavy-capable runway, so every heavy jet must run the ~960m detour.
     */
    private static PresetSpec buildLadderSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;

        AirportConfig.Airport.Runway rwN1 = makeEWRunway("RW-N1", ox - 60, ox + 280, oz - 70, y, 340.0, false, true, 1);
        AirportConfig.Airport.Runway rwN2 = makeEWRunway("RW-N2", ox - 60, ox + 280, oz - 44, y, 340.0, false, true, -1);
        AirportConfig.Airport.Runway rwS1 = makeNSRunway("RW-S1", ox + 120, oz - 300, oz + 40, y, 340.0, true, true, 1);
        AirportConfig.Airport.Runway rwS2 = makeNSRunway("RW-S2", ox + 94, oz - 300, oz + 40, y, 340.0, false, true, -1);
        AirportConfig.Airport.Runway rwE = makeEWRunway("RW-E", ox - 60, ox + 500, oz + 330, y, 560.0, false, true, 1);

        List<double[]> segs = new ArrayList<>();
        // ---------- Apron lanes ----------
        segs.add(seg(ox - 60, oz + 100, ox + 340, oz + 100));    // south main lane
        segs.add(seg(ox - 20, oz + 200, ox + 300, oz + 200));    // south rear heavy lane
        segs.add(seg(ox - 60, oz - 150, ox + 340, oz - 150));   // north lane
        // ---------- The ONLY north-south link: east end-around ----------
        segs.add(seg(ox + 340, oz - 150, ox + 340, oz + 100));
        // ---------- RW-N1 thresholds (north side) ----------
        segs.add(seg(ox - 60, oz - 150, ox - 60, oz - 70));
        segs.add(seg(ox + 280, oz - 150, ox + 280, oz - 70));
        // ---------- RW-N2 thresholds (south side, CROSSING the RW-N1 body) ----------
        segs.add(seg(ox - 60, oz + 100, ox - 60, oz - 44));
        segs.add(seg(ox + 280, oz + 100, ox + 280, oz - 44));
        // ---------- RW-S1 / RW-S2 thresholds ----------
        segs.add(seg(ox + 120, oz - 300, ox + 120, oz - 150));   // north thresholds
        segs.add(seg(ox + 94, oz - 300, ox + 94, oz - 150));
        segs.add(seg(ox + 120, oz + 100, ox + 120, oz + 40));    // south thresholds
        segs.add(seg(ox + 94, oz + 100, ox + 94, oz + 40));
        // ---------- RW-E parallel taxiway + thresholds + apron links ----------
        segs.add(seg(ox - 60, oz + 280, ox + 500, oz + 280));
        segs.add(seg(ox - 60, oz + 280, ox - 60, oz + 330));
        segs.add(seg(ox + 500, oz + 280, ox + 500, oz + 330));
        segs.add(seg(ox + 300, oz + 100, ox + 300, oz + 280));
        segs.add(seg(ox + 240, oz + 200, ox + 240, oz + 280));
        // ---------- 45-deg forward RETs ----------
        segs.add(seg(ox + 100, oz - 70, ox + 60, oz - 110));
        segs.add(seg(ox + 60, oz - 110, ox + 60, oz - 150));
        segs.add(seg(ox + 200, oz + 330, ox + 150, oz + 280));

        List<StandSpec> stands = new ArrayList<>();
        // South apron front row (north of the main lane): 7 light
        int[] frontXs = {ox - 40, ox - 8, ox + 30, ox + 160, ox + 190, ox + 220, ox + 250};
        for (int i = 0; i < frontXs.length; i++) {
            stands.add(makeStand(String.format(Locale.ROOT, "SF-%02d", i + 1),
                    frontXs[i], oz + 60, frontXs[i], oz + 100, 0.0f, null, StandRole.LIGHT));
        }
        // South apron rear heavy row: 4 HEAVY (RW-S1 is the only heavy-legal runway!)
        int[] heavyXs = {ox + 20, ox + 80, ox + 140, ox + 200};
        for (int i = 0; i < heavyXs.length; i++) {
            stands.add(makeStand(String.format(Locale.ROOT, "SH-%02d", i + 1),
                    heavyXs[i], oz + 240, heavyXs[i], oz + 200, 180.0f, "RW-S1", StandRole.HEAVY));
        }
        // North apron: 2 light + 2 MAYDAY (must run the end-around detour)
        stands.add(makeStand("NL-01", ox + 20, oz - 190, ox + 20, oz - 150, 0.0f, null, StandRole.LIGHT));
        stands.add(makeStand("NL-02", ox + 50, oz - 190, ox + 50, oz - 150, 0.0f, null, StandRole.LIGHT));
        stands.add(makeStand("NDMG-01", ox + 170, oz - 190, ox + 170, oz - 150, 0.0f, null, StandRole.MAYDAY_DAMAGED));
        stands.add(makeStand("NLOW-01", ox + 200, oz - 190, ox + 200, oz - 150, 0.0f, null, StandRole.MAYDAY_LOW_FUEL));

        AirportConfig.Airport ap = assembleAirport(Preset.LADDER, rwN1,
                List.of(rwN1, rwN2, rwS1, rwS2, rwE), stands, segs);
        return new PresetSpec(Preset.LADDER, ap, stands, new double[0][], ox, oy, oz);
    }

    /**
     * Hell 15 (RAZOR 剃刀地雷): every numeric gate is parked exactly on its threshold.
     * Lengths 150.0 (light ban line) / 220.0 (light tier-2/3 line) / 230.0 (heavy ban line) /
     * 340.0 (heavy tier-2/3 line) / 549.9 vs 550.0 (super-long line), runway spacing 199m vs 200m
     * (5s vs 0s separation), and a taxiway grazing a runway centerline at exactly 15.0m.
     * 24 aircraft mix departures with 5 concurrent MAYDAY landings.
     */
    private static PresetSpec buildRazorSpec(int ox, int oy, int oz) {
        double y = oy + 1.0;

        AirportConfig.Airport.Runway rw150 = makeEWRunway("RW-R150", ox - 60, ox + 90, oz - 400, y, 150.0, false, true, 1);
        AirportConfig.Airport.Runway rw220 = makeEWRunway("RW-R220", ox - 60, ox + 160, oz - 200, y, 220.0, false, true, -1);
        AirportConfig.Airport.Runway rw230 = makeEWRunway("RW-H230", ox - 60, ox + 170, oz - 1, y, 230.0, true, true, 1);
        AirportConfig.Airport.Runway rw340 = makeEWRunway("RW-H340", ox - 60, ox + 280, oz + 198, y, 340.0, true, true, -1);
        AirportConfig.Airport.Runway rw550 = makeEWRunway("RW-S550", ox - 60, ox + 490, oz + 399, y, 550.0, true, true, 1);
        AirportConfig.Airport.Runway rw549 = makeEWRunway("RW-S549", ox + 120, ox + 670, oz + 499, y, 549.9, false, true, -1);
        AirportConfig.Airport.Runway rwBlind = makeEWRunway("RW-BLIND-180", ox + 300, ox + 480, oz + 599, y, 180.0, false, false, 1);

        List<double[]> segs = new ArrayList<>();
        // ---------- Two vertical rails (west / east) ----------
        segs.add(seg(ox - 140, oz - 500, ox - 140, oz + 450));
        segs.add(seg(ox + 700, oz - 500, ox + 700, oz + 550));
        // ---------- Horizontal apron lanes ----------
        segs.add(seg(ox - 140, oz - 500, ox + 700, oz - 500));    // north lane
        segs.add(seg(ox - 140, oz - 300, ox + 200, oz - 300));    // lane A
        segs.add(seg(ox - 140, oz - 100, ox + 200, oz - 100));    // lane B
        segs.add(seg(ox - 140, oz + 300, ox + 700, oz + 300));    // lane C
        segs.add(seg(ox - 140, oz + 450, ox + 700, oz + 450));    // lane E
        segs.add(seg(ox + 280, oz + 550, ox + 700, oz + 550));    // lane F
        // ---------- Threshold connectors ----------
        segs.add(seg(ox - 60, oz - 500, ox - 60, oz - 400));      // RW-R150 west
        segs.add(seg(ox + 90, oz - 500, ox + 90, oz - 400));      // RW-R150 east
        segs.add(seg(ox - 60, oz - 300, ox - 60, oz - 200));      // RW-R220 west
        segs.add(seg(ox + 160, oz - 300, ox + 160, oz - 200));    // RW-R220 east
        segs.add(seg(ox - 60, oz - 100, ox - 60, oz - 1));        // RW-H230 west
        segs.add(seg(ox + 170, oz - 100, ox + 170, oz - 1));      // RW-H230 east
        segs.add(seg(ox - 60, oz + 300, ox - 60, oz + 198));      // RW-H340 west
        segs.add(seg(ox + 280, oz + 300, ox + 280, oz + 198));    // RW-H340 east
        segs.add(seg(ox - 60, oz + 450, ox - 60, oz + 399));      // RW-S550 west
        segs.add(seg(ox + 490, oz + 450, ox + 490, oz + 399));    // RW-S550 east
        segs.add(seg(ox + 120, oz + 450, ox + 120, oz + 499));    // RW-S549 west
        segs.add(seg(ox + 670, oz + 450, ox + 670, oz + 499));    // RW-S549 east
        segs.add(seg(ox + 300, oz + 550, ox + 300, oz + 599));    // RW-BLIND single connector
        // ---------- Grazing taxiway: exactly 15.0m from the RW-S550 centerline ----------
        segs.add(seg(ox + 300, oz + 414, ox + 400, oz + 414));
        segs.add(seg(ox + 300, oz + 300, ox + 300, oz + 414));
        segs.add(seg(ox + 400, oz + 414, ox + 400, oz + 450));
        // ---------- 45-deg forward RET on RW-S550 ----------
        segs.add(seg(ox + 300, oz + 399, ox + 250, oz + 350));

        List<StandSpec> stands = new ArrayList<>();
        // North lane, north row: 4 HEAVY
        int[] hv = {ox - 100, ox - 20, ox + 60, ox + 140};
        for (int i = 0; i < hv.length; i++) {
            stands.add(makeStand(String.format(Locale.ROOT, "RH-%02d", i + 1),
                    hv[i], oz - 540, hv[i], oz - 500, 0.0f, "RW-S550", StandRole.HEAVY));
        }
        // North lane, south row: 3 MAYDAY (2 damaged + 1 low fuel)
        stands.add(makeStand("NDMG-01", ox - 20, oz - 460, ox - 20, oz - 500, 180.0f, null, StandRole.MAYDAY_DAMAGED));
        stands.add(makeStand("NDMG-02", ox + 110, oz - 460, ox + 110, oz - 500, 180.0f, null, StandRole.MAYDAY_DAMAGED));
        stands.add(makeStand("NLOW-01", ox + 220, oz - 460, ox + 220, oz - 500, 180.0f, null, StandRole.MAYDAY_LOW_FUEL));
        // Lane A south row: 4 light + 1 MAYDAY
        int[] laneA = {ox - 120, ox - 20, ox + 20, ox + 60, ox + 100};
        for (int i = 0; i < laneA.length; i++) {
            StandRole role = (i == 4) ? StandRole.MAYDAY_LOW_FUEL : StandRole.LIGHT;
            stands.add(makeStand(String.format(Locale.ROOT, "A-%02d", i + 1),
                    laneA[i], oz - 260, laneA[i], oz - 300, 180.0f, null, role));
        }
        // Lane B north row: 4 light
        int[] laneB = {ox - 100, ox - 20, ox + 60, ox + 140};
        for (int i = 0; i < laneB.length; i++) {
            stands.add(makeStand(String.format(Locale.ROOT, "B-%02d", i + 1),
                    laneB[i], oz - 140, laneB[i], oz - 100, 0.0f, null, StandRole.LIGHT));
        }
        // Lane C south row: 3 light + 1 MAYDAY
        int[] laneC = {ox - 100, ox - 20, ox + 60, ox + 140};
        for (int i = 0; i < laneC.length; i++) {
            StandRole role = (i == 3) ? StandRole.MAYDAY_DAMAGED : StandRole.LIGHT;
            stands.add(makeStand(String.format(Locale.ROOT, "C-%02d", i + 1),
                    laneC[i], oz + 340, laneC[i], oz + 300, 180.0f, null, role));
        }
        // Lane E north row (east of the grazing taxiway): 2 light
        stands.add(makeStand("E-01", ox + 150, oz + 430, ox + 150, oz + 450, 0.0f, null, StandRole.LIGHT));
        stands.add(makeStand("E-02", ox + 200, oz + 430, ox + 200, oz + 450, 0.0f, null, StandRole.LIGHT));
        // Lane F north row: 2 light
        stands.add(makeStand("F-01", ox + 350, oz + 530, ox + 350, oz + 550, 0.0f, null, StandRole.LIGHT));
        stands.add(makeStand("F-02", ox + 400, oz + 530, ox + 400, oz + 550, 0.0f, null, StandRole.LIGHT));

        AirportConfig.Airport ap = assembleAirport(Preset.RAZOR, rw550,
                List.of(rw150, rw220, rw230, rw340, rw550, rw549, rwBlind), stands, segs);
        return new PresetSpec(Preset.RAZOR, ap, stands, new double[0][], ox, oy, oz);
    }

    // =========================================================================
    // Helper builders for runways, stands, and AirportConfig
    // =========================================================================

    private static double[] seg(double x1, double z1, double x2, double z2) {
        return new double[]{x1 + 0.5, z1 + 0.5, x2 + 0.5, z2 + 0.5};
    }

    private static AirportConfig.Airport.Runway makeEWRunway(String id, int startX, int endX, int z, double y,
                                                             double len, boolean heavy, boolean bidir, int turnSide) {
        AirportConfig.Airport.Runway rw = new AirportConfig.Airport.Runway();
        rw.id = id;
        rw.heavyAllowed = heavy;
        rw.bidirectionalTakeoff = bidir;
        rw.minX = startX - 15.0;
        rw.maxX = endX + 15.0;
        rw.minZ = z - 12.0;
        rw.maxZ = z + 12.0;
        rw.touchdownX = (endX - 20) + 0.5;
        rw.touchdownY = y;
        rw.touchdownZ = z + 0.5;
        rw.headingYaw = 90.0f; // Land East -> West
        rw.runwayLength = len;
        rw.holdAltitude = y + 59.0;
        rw.straightLength = 380.0;
        rw.patternWidth = 220.0;
        rw.turnSide = turnSide;
        rw.takeoffStartX = startX + 0.5;
        rw.takeoffStartZ = z + 0.5;
        rw.takeoffYaw = -90.0f; // Takeoff West -> East
        return rw;
    }

    private static AirportConfig.Airport.Runway makeNSRunway(String id, int x, int startZ, int endZ, double y,
                                                             double len, boolean heavy, boolean bidir, int turnSide) {
        AirportConfig.Airport.Runway rw = new AirportConfig.Airport.Runway();
        rw.id = id;
        rw.heavyAllowed = heavy;
        rw.bidirectionalTakeoff = bidir;
        rw.minX = x - 12.0;
        rw.maxX = x + 12.0;
        rw.minZ = startZ - 15.0;
        rw.maxZ = endZ + 15.0;
        rw.touchdownX = x + 0.5;
        rw.touchdownY = y;
        rw.touchdownZ = (endZ - 20) + 0.5;
        rw.headingYaw = 180.0f; // Land South -> North (-Z)
        rw.runwayLength = len;
        rw.holdAltitude = y + 59.0;
        rw.straightLength = 380.0;
        rw.patternWidth = 220.0;
        rw.turnSide = turnSide;
        rw.takeoffStartX = x + 0.5;
        rw.takeoffStartZ = startZ + 0.5;
        rw.takeoffYaw = 0.0f; // Takeoff North -> South (+Z)
        return rw;
    }

    private static StandSpec makeStand(String id, int parkX, int parkZ, int entryX, int entryZ,
                                       float exitYaw, String preferredRunway, StandRole role) {
        AirportConfig.Airport.Hangar h = new AirportConfig.Airport.Hangar(
                id, parkX + 0.5, parkZ + 0.5, entryX + 0.5, entryZ + 0.5, exitYaw);
        h.size = (role == StandRole.HEAVY) ? "heavy" : "standard";
        h.preferredRunway = preferredRunway;
        return new StandSpec(h, role);
    }

    private static AirportConfig.Airport assembleAirport(Preset preset, AirportConfig.Airport.Runway primary,
                                                         List<AirportConfig.Airport.Runway> runways,
                                                         List<StandSpec> stands, List<double[]> segs) {
        AirportConfig.Airport ap = new AirportConfig.Airport(
                preset.displayName, "runway",
                primary.touchdownX, primary.touchdownY, primary.touchdownZ,
                primary.headingYaw, primary.runwayLength, primary.holdAltitude,
                primary.straightLength, primary.patternWidth, primary.turnSide);
        ap.takeoffStartX = primary.takeoffStartX;
        ap.takeoffStartZ = primary.takeoffStartZ;
        ap.takeoffYaw = primary.takeoffYaw;
        ap.runways = new ArrayList<>(runways);
        List<AirportConfig.Airport.Hangar> hangars = new ArrayList<>(stands.size());
        for (StandSpec s : stands) hangars.add(s.hangar());
        ap.hangars = hangars;
        ap.customTaxiwaySegments = segs.toArray(new double[0][]);
        return ap;
    }

    // =========================================================================
    // Concrete block painting (100% synced with PresetSpec coordinates)
    // =========================================================================

    private static void paintSpec(ServerLevel level, PresetSpec spec, int oy) {
        BlockState gray = Blocks.WHITE_GLAZED_TERRACOTTA.defaultBlockState();       // GRAY_CONCRETE (runway)
        BlockState white = Blocks.GREEN_CONCRETE_POWDER.defaultBlockState();      // WHITE_CONCRETE (markings)
        BlockState black = Blocks.LIGHT_GRAY_GLAZED_TERRACOTTA.defaultBlockState();      // BLACK_CONCRETE (taxiway)
        BlockState yellow = Blocks.GREEN_SHULKER_BOX.defaultBlockState();     // YELLOW_CONCRETE (centerlines)
        BlockState lightGray = Blocks.ORANGE_GLAZED_TERRACOTTA.defaultBlockState();  // LIGHT_GRAY_CONCRETE (pads)
        BlockState red = Blocks.GRAY_GLAZED_TERRACOTTA.defaultBlockState();        // RED_CONCRETE (banned/damaged)
        BlockState orange = Blocks.PURPLE_SHULKER_BOX.defaultBlockState();     // ORANGE_CONCRETE (short/low-fuel)
        BlockState blue = Blocks.YELLOW_GLAZED_TERRACOTTA.defaultBlockState();       // BLUE_CONCRETE (heavy)
        BlockState cyan = Blocks.MAGENTA_GLAZED_TERRACOTTA.defaultBlockState();       // CYAN_CONCRETE (super-long/return-loop)

        // 1. Paint all taxiway segments first (so runways cleanly overlay intersections)
        if (spec.airport().customTaxiwaySegments != null) {
            for (double[] s : spec.airport().customTaxiwaySegments) {
                paintSegment(level, (int) Math.floor(s[0]), (int) Math.floor(s[1]),
                        (int) Math.floor(s[2]), (int) Math.floor(s[3]), oy, black, yellow, 4);
            }
        }
        // Highlight dedicated return loops in cyan edges
        for (double[] s : spec.returnLoopSegments()) {
            paintSegment(level, (int) Math.floor(s[0]), (int) Math.floor(s[1]),
                    (int) Math.floor(s[2]), (int) Math.floor(s[3]), oy, black, cyan, 4);
        }

        // 2. Paint all stands + connector spokes
        for (StandSpec st : spec.stands()) {
            AirportConfig.Airport.Hangar h = st.hangar();
            int px = (int) Math.floor(h.parkX);
            int pz = (int) Math.floor(h.parkZ);
            int ex = (int) Math.floor(h.entryX());
            int ez = (int) Math.floor(h.entryZ);
            paintSegment(level, px, pz, ex, ez, oy, black, yellow, 3);
            int half = (st.role() == StandRole.HEAVY) ? 13 : 9;
            fillRect(level, px - half, px + half, pz - half, pz + half, oy, lightGray);
            BlockState border = switch (st.role()) {
                case HEAVY -> blue;
                case MAYDAY_DAMAGED -> red;
                case MAYDAY_LOW_FUEL -> orange;
                case LIGHT -> null;
            };
            if (border != null) {
                paintBorder(level, px - half, px + half, pz - half, pz + half, oy, border);
            }
            // Centerline inside stand
            paintLine(level, px, pz, ex, ez, oy, yellow);
        }

        // 3. Paint all runways last (clean crisp pavement & tier-colored threshold cues)
        for (AirportConfig.Airport.Runway rw : spec.airport().runways()) {
            int minX = (int) Math.floor(rw.minX);
            int maxX = (int) Math.floor(rw.maxX);
            int minZ = (int) Math.floor(rw.minZ);
            int maxZ = (int) Math.floor(rw.maxZ);
            fillRect(level, minX, maxX, minZ, maxZ, oy, gray);

            BlockState cue = white;
            if (rw.runwayLength < 150.0) cue = red;
            else if (rw.runwayLength < 250.0) cue = orange;
            else if (rw.runwayLength >= 550.0) cue = cyan;

            boolean ew = (maxX - minX) >= (maxZ - minZ);
            if (ew) {
                int cz = (int) Math.floor(rw.touchdownZ);
                for (int x = minX + 12; x <= maxX - 12; x++) {
                    if (((x - minX) / 6) % 2 == 0) set(level, x, oy, cz, white);
                }
                for (int z = cz - 10; z <= cz + 10; z += 2) {
                    for (int dx = 0; dx < 5; dx++) {
                        set(level, minX + 10 + dx, oy, z, cue);
                        set(level, maxX - 10 - dx, oy, z, cue);
                    }
                }
            } else {
                int cx = (int) Math.floor(rw.touchdownX);
                for (int z = minZ + 12; z <= maxZ - 12; z++) {
                    if (((z - minZ) / 6) % 2 == 0) set(level, cx, oy, z, white);
                }
                for (int x = cx - 10; x <= cx + 10; x += 2) {
                    for (int dz = 0; dz < 5; dz++) {
                        set(level, x, oy, minZ + 10 + dz, cue);
                        set(level, x, oy, maxZ - 10 - dz, cue);
                    }
                }
            }
        }
    }

    private static void paintSegment(ServerLevel level, int x1, int z1, int x2, int z2, int y,
                                     BlockState surface, BlockState line, int halfWidth) {
        int steps = Math.max(Math.abs(x2 - x1), Math.abs(z2 - z1));
        if (steps == 0) {
            fillRect(level, x1 - halfWidth, x1 + halfWidth, z1 - halfWidth, z1 + halfWidth, y, surface);
            set(level, x1, y, z1, line);
            return;
        }
        for (int i = 0; i <= steps; i++) {
            int cx = (int) Math.round(x1 + (x2 - x1) * (double) i / steps);
            int cz = (int) Math.round(z1 + (z2 - z1) * (double) i / steps);
            fillRect(level, cx - halfWidth, cx + halfWidth, cz - halfWidth, cz + halfWidth, y, surface);
        }
        paintLine(level, x1, z1, x2, z2, y, line);
    }

    private static void paintLine(ServerLevel level, int x1, int z1, int x2, int z2, int y, BlockState line) {
        int steps = Math.max(Math.abs(x2 - x1), Math.abs(z2 - z1));
        if (steps == 0) {
            set(level, x1, y, z1, line);
            return;
        }
        for (int i = 0; i <= steps; i++) {
            int cx = (int) Math.round(x1 + (x2 - x1) * (double) i / steps);
            int cz = (int) Math.round(z1 + (z2 - z1) * (double) i / steps);
            set(level, cx, y, cz, line);
        }
    }

    private static void paintBorder(ServerLevel level, int x1, int x2, int z1, int z2, int y, BlockState state) {
        for (int x = x1; x <= x2; x++) {
            set(level, x, y, z1, state);
            set(level, x, y, z2, state);
        }
        for (int z = z1; z <= z2; z++) {
            set(level, x1, y, z, state);
            set(level, x2, y, z, state);
        }
    }

    // =========================================================================
    // Fleet spawning (Light / Heavy / Battle-Damaged / Low-Fuel MAYDAY)
    // =========================================================================

    private static int spawnFleet(ServerLevel level, PresetSpec spec) {
        EntityType<?> lightType = findLightJetType();
        EntityType<?> heavyType = findHeavyJetType(lightType);
        if (lightType == null) return 0;

        int count = 0;
        for (StandSpec st : spec.stands()) {
            AirportConfig.Airport.Hangar h = st.hangar();
            EntityType<?> type = (st.role() == StandRole.HEAVY && heavyType != null) ? heavyType : lightType;
            Entity e = type.create(level);
            if (!(e instanceof VehicleEntity v)) continue;
            v.moveTo(h.parkX, spec.airport().touchdownY + 0.5, h.parkZ, h.exitYaw, 0f);
            v.setYRot(h.exitYaw);
            v.yRotO = h.exitYaw;
            v.setServerYaw(h.exitYaw);
            v.setGearUp(false);
            if (v.hasEnergyStorage()) {
                int maxE = v.getMaxEnergy();
                if (st.role() == StandRole.MAYDAY_LOW_FUEL) {
                    // 8% energy -> strictly below 15% MAYDAY threshold!
                    v.setEnergy(Math.max(1, (int) Math.round(maxE * 0.08)));
                } else {
                    v.setEnergy(maxE);
                }
            }
            if (st.role() == StandRole.MAYDAY_DAMAGED) {
                // 22% health -> strictly below 30% MAYDAY battle-damage threshold!
                float maxHp = v.getMaxHealth();
                if (maxHp > 0f) {
                    v.setHealth(Math.max(5.0f, maxHp * 0.22f));
                }
            }
            if (level.addFreshEntity(v)) {
                count++;
            }
        }
        return count;
    }

    // =========================================================================
    // Legacy single-runway barebones testfield (100% preserved)
    // =========================================================================

    public static int build(ServerPlayer player, int requestedLength) {
        ServerLevel level = player.serverLevel();
        int runwayLen = Math.max(180, Math.min(450, requestedLength));

        int ox = (int) Math.floor(player.getX());
        int oy = (int) Math.floor(player.getY()) - 1;
        int oz = (int) Math.floor(player.getZ()) + 95; // Runway sits 95m south of player

        int endAX = ox;
        int endBX = ox + runwayLen + (runwayLen >= 260 ? 30 : 0);
        int twyZ = oz - 50;
        int parkZ = oz - 80;
        int touchdownX = endBX - 20;
        int retRunwayX = runwayLen >= 260 ? (touchdownX - 200) : (ox + (int) Math.round(runwayLen * 0.42));
        int retTwyX = retRunwayX - 50; // 45-deg forward exit for East->West landing

        BlockState gray = Blocks.WHITE_GLAZED_TERRACOTTA.defaultBlockState();       // GRAY_CONCRETE (runway)
        BlockState white = Blocks.GREEN_CONCRETE_POWDER.defaultBlockState();      // WHITE_CONCRETE (markings)
        BlockState black = Blocks.LIGHT_GRAY_GLAZED_TERRACOTTA.defaultBlockState();      // BLACK_CONCRETE (taxiway)
        BlockState yellow = Blocks.GREEN_SHULKER_BOX.defaultBlockState();     // YELLOW_CONCRETE (centerlines)
        BlockState lightGray = Blocks.ORANGE_GLAZED_TERRACOTTA.defaultBlockState();  // LIGHT_GRAY_CONCRETE (pads)

        fillRect(level, endAX - 15, endBX + 15, oz - 12, oz + 12, oy, gray);
        for (int x = endAX + 8; x <= endBX - 8; x++) {
            if (((x - endAX) / 6) % 2 == 0) {
                set(level, x, oy, oz, white);
            }
        }
        for (int z = oz - 10; z <= oz + 10; z += 2) {
            for (int dx = 0; dx < 5; dx++) {
                set(level, endAX + dx, oy, z, white);
                set(level, endBX - dx, oy, z, white);
            }
        }

        fillRect(level, endAX - 15, endBX + 15, twyZ - 4, twyZ + 4, oy, black);
        for (int x = endAX - 10; x <= endBX + 10; x++) {
            set(level, x, oy, twyZ, yellow);
        }

        fillRect(level, endAX - 4, endAX + 4, twyZ, oz - 13, oy, black);
        fillRect(level, endBX - 4, endBX + 4, twyZ, oz - 13, oy, black);
        for (int z = twyZ; z <= oz - 13; z++) {
            set(level, endAX, oy, z, yellow);
            set(level, endBX, oy, z, yellow);
        }

        for (int i = 0; i <= 50; i++) {
            int cx = retRunwayX - i;
            int cz = oz - i;
            if (cz <= oz - 12) {
                fillRect(level, cx - 3, cx + 3, cz - 2, cz + 2, oy, black);
            }
            if (cz <= oz - 12 && cz >= twyZ) {
                set(level, cx, oy, cz, yellow);
            }
        }

        List<AirportConfig.Airport.Hangar> hangars = new ArrayList<>();
        int count = 10;
        double span = (endBX - endAX) - 10.0;
        for (int i = 0; i < count; i++) {
            int hx = (int) Math.round((endAX + 5.0) + span * i / (count - 1.0));
            fillRect(level, hx - 9, hx + 9, parkZ - 9, parkZ + 9, oy, lightGray);
            fillRect(level, hx - 3, hx + 3, parkZ + 10, twyZ - 4, oy, black);
            for (int z = parkZ; z <= twyZ; z++) {
                set(level, hx, oy, z, yellow);
            }
            AirportConfig.Airport.Hangar h = new AirportConfig.Airport.Hangar(
                    String.format(Locale.ROOT, "T-%02d", i + 1),
                    hx + 0.5, parkZ + 0.5, twyZ + 0.5, 0.0f
            );
            h.size = "standard";
            h.preferredRunway = "RW-TEST";
            hangars.add(h);
        }

        AirportConfig.Airport ap = new AirportConfig.Airport(
                TESTFIELD_NAME, "runway",
                touchdownX + 0.5, oy + 1.0, oz + 0.5,
                90.0f,
                runwayLen, oy + 60.0, 380.0, 220.0, 1
        );
        ap.taxiwayZ = twyZ + 0.5;
        ap.connectorXs = new double[]{endAX + 0.5, endBX + 0.5};
        ap.takeoffStartX = endAX + 0.5;
        ap.takeoffStartZ = oz + 0.5;
        ap.takeoffYaw = -90.0f;

        AirportConfig.Airport.Runway rw = new AirportConfig.Airport.Runway();
        rw.id = "RW-TEST";
        rw.heavyAllowed = true;
        rw.bidirectionalTakeoff = true;
        rw.minX = endAX - 15.0;
        rw.maxX = endBX + 15.0;
        rw.minZ = oz - 12.0;
        rw.maxZ = oz + 12.0;
        rw.touchdownX = touchdownX + 0.5;
        rw.touchdownY = oy + 1.0;
        rw.touchdownZ = oz + 0.5;
        rw.headingYaw = 90.0f;
        rw.runwayLength = runwayLen;
        rw.holdAltitude = oy + 60.0;
        rw.straightLength = 380.0;
        rw.patternWidth = 220.0;
        rw.turnSide = 1;
        rw.takeoffStartX = endAX + 0.5;
        rw.takeoffStartZ = oz + 0.5;
        rw.takeoffYaw = -90.0f;
        ap.runways = List.of(rw);
        ap.hangars = hangars;
        ap.customTaxiwaySegments = new double[][]{
                {endAX - 10.0 + 0.5, twyZ + 0.5, endBX + 10.0 + 0.5, twyZ + 0.5},
                {endAX + 0.5, twyZ + 0.5, endAX + 0.5, oz + 0.5},
                {endBX + 0.5, twyZ + 0.5, endBX + 0.5, oz + 0.5},
                {retRunwayX + 0.5, oz + 0.5, retTwyX + 0.5, twyZ + 0.5}
        };
        AirportConfig.putOrReplaceAirport(ap);

        int spawned = spawnJets(level, ap);

        if (!player.isHolding(ModItems.TACTICAL_STRIKE_MAP.get())) {
            player.addItem(new ItemStack(ModItems.TACTICAL_STRIKE_MAP.get()));
        }

        boolean pingPongEnabled = RunwayTower.canOppositePrePosition(
                RunwayTower.computeTargetRollDist(runwayLen, false), false, false, runwayLen);
        player.sendSystemMessage(Component.literal(String.format(
                "§a[极限测试场] 已生成 %dm 单跑道简陋机场（西头 X=%d / 东头 X=%d / 45°脱离 X=%d），刷出 %d 架战机！",
                runwayLen, endAX, endBX, retRunwayX, spawned)));
        player.sendSystemMessage(Component.literal(pingPongEnabled
                ? "§b[调度模式] §e乒乓交替预落位已自动开启（西5 + 东5）§7 · 打开手里【战术空袭地图】框选10架点击远处目标即可开测！"
                : "§6[调度模式] §c短跑道安全门禁触发：已自动退化为单机清空保守模式§7 · 打开【战术空袭地图】即可对比测试！"));
        return 1;
    }

    private static int spawnJets(ServerLevel level, AirportConfig.Airport ap) {
        EntityType<?> jetType = findLightJetType();
        if (jetType == null) return 0;
        int count = 0;
        for (AirportConfig.Airport.Hangar h : ap.hangars) {
            Entity e = jetType.create(level);
            if (!(e instanceof VehicleEntity v)) continue;
            v.moveTo(h.parkX, ap.touchdownY + 0.5, h.parkZ, h.exitYaw, 0f);
            v.setYRot(h.exitYaw);
            v.yRotO = h.exitYaw;
            v.setServerYaw(h.exitYaw);
            v.setGearUp(false);
            if (v.hasEnergyStorage()) {
                v.setEnergy(v.getMaxEnergy());
            }
            if (level.addFreshEntity(v)) {
                count++;
            }
        }
        return count;
    }

    private static EntityType<?> findLightJetType() {
        String[] preferred = {
                "superbwarfare:a_10a",
                "dragonrise_reforge:j20",
                "dragonrise_reforge:f16c",
                "dragonrise_reforge:f14"
        };
        for (String id : preferred) {
            EntityType<?> t = ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation(id));
            if (t != null) return t;
        }
        return null;
    }

    private static EntityType<?> findHeavyJetType(EntityType<?> fallback) {
        String[] preferred = {
                "dragonrise_reforge:b52",
                "ashvehicle:b_2",
                "ashvehicle:b-2",
                "dragonrise_reforge:b_2",
                "dragonrise_reforge:ac_130h",
                "ashvehicle:ac_130h"
        };
        for (String id : preferred) {
            EntityType<?> t = ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation(id));
            if (t != null) return t;
        }
        // Fallback: scan registry for any bomber/gunship in AircraftCatalog
        for (ResourceLocation key : ForgeRegistries.ENTITY_TYPES.getKeys()) {
            String path = key.getPath().toLowerCase(Locale.ROOT);
            if (path.contains("b52") || path.contains("b_2") || path.contains("b-2") || path.contains("ac_130") || path.contains("ac130")) {
                EntityType<?> t = ForgeRegistries.ENTITY_TYPES.getValue(key);
                if (t != null) return t;
            }
        }
        return fallback;
    }

    private static void fillRect(ServerLevel level, int x1, int x2, int z1, int z2, int y, BlockState state) {
        int lx = Math.min(x1, x2), hx = Math.max(x1, x2);
        int lz = Math.min(z1, z2), hz = Math.max(z1, z2);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = lx; x <= hx; x++) {
            for (int z = lz; z <= hz; z++) {
                pos.set(x, y, z);
                level.setBlock(pos, state, 2);
            }
        }
    }

    private static void set(ServerLevel level, int x, int y, int z, BlockState state) {
        level.setBlock(new BlockPos(x, y, z), state, 2);
    }
}
