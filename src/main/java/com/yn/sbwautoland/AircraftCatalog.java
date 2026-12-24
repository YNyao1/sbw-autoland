package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Only the modern fixed-wing aircraft explicitly supported by the CAS flight director. */
public final class AircraftCatalog {
    public static final int CLASS_FIGHTER = 1;
    public static final int CLASS_STRIKE = 2;
    public static final int CLASS_CAS = 3;
    public static final int CLASS_GUNSHIP_ORBIT = 4;
    public static final int CLASS_BOMBER = 5;

    public static final int AUTO = -1;
    public static final int CARPET = 2;
    public static final int HEAVY = 1;
    public static final int STANDOFF = 3;
    public static final int MIXED_CAS = 4;
    public static final int CAS_AGM = 5;
    public static final int ORBIT = 6;
    public static final int SCALP = 7;
    public static final int BOMBER_CARPET = 8;
    public static final int BOMBER_HEAVY = 9;
    public static final int BOMBER_STEALTH = 10;
    public static final int Q5_NUKE = 11;

    public static final String MK82 = "superbwarfare:mk_82";
    public static final String MK84 = "superbwarfare:mk_84";
    public static final String AGM65 = "superbwarfare:agm_65";
    public static final String CRUISE = "superbwarfare:ru_3m14_missile";
    public static final String SMALL_CANNON = "superbwarfare:small_cannon_shell";
    public static final String ROCKET = "superbwarfare:small_rocket";
    public static final String CANNON = "superbwarfare:cannon_shell";

    public record Loadout(int mode, String label, String projectile, String fallback) {}
    public record Aircraft(String key, String name, String country, int aircraftClass,
                           boolean drone, List<Loadout> loadouts) {
        public String displayName() { return name + " [第" + aircraftClass + "类]"; }
        public Loadout loadout(int requested) {
            return loadouts.stream().filter(o -> o.mode()!=Q5_NUKE && o.mode()==requested).findFirst()
                    .orElseGet(() -> loadouts.stream().filter(o -> o.mode()!=Q5_NUKE).findFirst().orElseThrow());
        }
    }

    private static final Set<String> EXCLUDED = Set.of("ju_87", "f4u", "camel", "tom_6", "kv_16",
            "tjgc", "spacebag", "ik_locust", "ik_fightcat", "zelensky", "c130");
    private static final Map<String, Aircraft> AIRCRAFT = new HashMap<>();

    static {
        // Class 1: Stealth / Air-Superiority Standoff Fighters (DragonRise + AshVehicle + DNV)
        fighter("j20", "J-20", "中", "j-20"); fighter("j20vtol", "J-20C VTOL", "中");
        fighter("j35", "J-35", "中"); fighter("j11", "J-11B", "中");
        fighter("j10c", "J-10C", "中"); fighter("j8", "J-8B", "中");
        fighter("jf17", "JF-17", "中");
        fighter("f14", "F-14", "美"); fighter("fa18e", "F/A-18E 超级大黄蜂", "美", "f-18");
        fighter("f-22", "F-22 猛禽", "美"); fighter("f-35a", "F-35A 闪电II", "美");
        fighter("yf-23", "YF-23 黑寡妇II", "美"); fighter("f-4", "F-4 鬼怪II", "美");
        fighter("su-57", "Su-57 恶棍", "俄"); fighter("su-27", "Su-27 侧卫", "俄");
        fighter("su-33", "Su-33 海侧卫", "俄"); fighter("mig_29", "MiG-29 支点", "俄");
        fighter("jas39e", "JAS 39E 鹰狮", "欧", "f-39e"); fighter("refaleaa", "Rafale 制空型", "欧");
        fighter("eurofighter", "台风 Eurofighter", "欧");
        fighter("f_2", "F-2 支援战斗机", "日");
        fighter("aircraft", "飞鹰型舰载机", "舰载");

        // Class 2: Multirole Strike / Fighter-Bombers
        strike("rafale_c", "Rafale C 阵风", "法", "6×MK-82 连投地毯轰炸",
                "MK-84 (2000磅) 重磅钻地弹", MK84, true, "refale");
        strike("f15e", "F-15E 攻击鹰", "美", "6×MK-82 自由落体航弹",
                "GBU-24 宝石路 III 重磅钻地弹", "dragonrise_reforge:gbu_24", false, "f_15");
        strike("f16c", "F-16C 战隼", "美", "6×MK-82 自由落体航弹",
                "GBU-24 宝石路 III 重磅钻地弹", "dragonrise_reforge:gbu_24", false, "f_16");
        strike("j16", "J-16", "中", "6×250kg 航空炸弹连投", "500kg/1000kg 重磅钻地航弹", MK84, false, "j_16");
        strike("j15t", "J-15T", "中", "6×250kg 航空炸弹连投", "500kg/1000kg 重磅钻地航弹", MK84, false);
        strike("j10", "J-10", "中", "6×250kg 航空炸弹连投", "500kg/1000kg 重磅钻地航弹", MK84, false);
        strike("su24m", "Su-24M 击剑手", "俄", "6×FAB-250 航弹连投", "KAB-1500 重磅钻地航弹", MK84, false);
        strike("su-34", "Su-34 鸭嘴兽", "俄", "6×FAB-250 航弹连投", "KAB-1500 重磅钻地航弹", MK84, false);

        // Class 3: Dedicated Close-Air-Support Attackers (2-pass Gun+Rocket -> Bomb)
        register("a_10a", "A-10A 雷电II", "美", CLASS_CAS, false, List.of(
                option(MIXED_CAS, "美", "30mm GAU-8 + 火蛇70mm火箭弹 → MK-82", MK82, MK82),
                option(CAS_AGM, "美", "两轮混合舔地 + AGM-65 小牛", AGM65, AGM65)));
        register("av8b", "AV-8B 鹞式", "美", CLASS_CAS, false, List.of(
                option(MIXED_CAS, "美", "25mm GAU-12 + Hydra-70 → 500kg 投弹", MK82, MK82)));
        register("q5", "Q-5 强五", "中", CLASS_CAS, false, List.of(
                option(MIXED_CAS, "中", "30mm 机炮 + 70mm 火箭弹齐射 → 500kg 投弹", MK82, MK82),
                option(Q5_NUKE, "中", "「狂飙一号」全程加力超低空甩投核突防", "sbw_autoland:kuangbiao", MK82)));
        register("su-25", "Su-25 蛙足", "俄", CLASS_CAS, false, List.of(
                option(MIXED_CAS, "俄", "30mm GSh-30-2 + S-8 火箭弹 → FAB-250", MK82, MK82)));

        // Class 4: Gunship & UCAV Orbit Formation (AC-130 + 2x MQ-9 / X-47B)
        register("ac_130h", "AC-130H/U 空中炮艇", "美", CLASS_GUNSHIP_ORBIT, false, List.of(
                option(ORBIT, "美", "105mm 榴弹炮 + 40mm 博福斯 + 25mm 加特林", CANNON, CANNON)), "ac130", "ac130u");
        register("mq9_reaper", "MQ-9 死神", "美", CLASS_GUNSHIP_ORBIT, true, List.of(
                option(ORBIT, "美", "AGM-114 地狱火 + GBU-12 激光制导炸弹", AGM65, AGM65)), "reaper");
        register("x-47b", "X-47B 隐身无人攻击机", "美", CLASS_GUNSHIP_ORBIT, true, List.of(
                option(ORBIT, "美", "隐身盘旋制导导弹 + GBU-12 投弹", AGM65, AGM65)));

        // Class 5: Strategic Bomber Formation (B-52, B-2 Spirit, F-117 Nighthawk)
        register("b52", "B-52 同温层堡垒", "美", CLASS_BOMBER, false, List.of(
                option(BOMBER_CARPET, "美", "16×MK-82 战略级超长地毯轰炸", MK82, MK82),
                option(BOMBER_HEAVY, "美", "4×MK-84 战略重磅连投", MK84, MK84)));
        register("b-2", "B-2 幽灵隐身轰炸机", "美", CLASS_BOMBER, false, List.of(
                option(BOMBER_HEAVY, "美", "4×GBU-24 隐身重磅钻地连投", "dragonrise_reforge:gbu_24", MK84),
                option(BOMBER_CARPET, "美", "12×MK-82 隐身地毯轰炸", MK82, MK82)));
        register("f-117", "F-117 夜鹰隐身攻击机", "美", CLASS_BOMBER, false, List.of(
                option(BOMBER_STEALTH, "美", "2×GBU-24 夜鹰精确钻地打击", "dragonrise_reforge:gbu_24", MK84)));
    }

    private static Loadout option(int mode, String country, String label, String projectile, String fallback) {
        return new Loadout(mode, "[" + country + "] " + label, projectile, fallback);
    }

    private static void fighter(String key, String name, String country, String... aliases) {
        String label = switch (country) {
            case "中" -> "KD-88 / YJ-91 防区外空地导弹";
            case "美" -> "AGM-65 小牛 / AGM-84 防区外导弹";
            case "俄" -> "Kh-31 / Kh-38 防区外空地导弹";
            case "欧" -> "流星 / MICA / 空地导弹";
            case "日" -> "ASM-2 防区外空地导弹";
            default -> "防区外空地导弹";
        };
        register(key, name, country, CLASS_FIGHTER, false, List.of(
                option(STANDOFF, country, label + " + 穿烟通场", AGM65, AGM65)), aliases);
    }

    private static void strike(String key, String name, String country, String carpet, String heavy,
                               String heavyProjectile, boolean scalp, String... aliases) {
        List<Loadout> options = new java.util.ArrayList<>();
        options.add(option(CARPET, country, carpet, MK82, MK82));
        options.add(option(HEAVY, country, heavy, heavyProjectile, MK84));
        if (scalp) options.add(option(SCALP, country, "SCALP-EG 风暴阴影隐身巡航导弹",
                "ultimaratio:scalp_eg", CRUISE));
        register(key, name, country, CLASS_STRIKE, false, List.copyOf(options), aliases);
    }

    private static void register(String key, String name, String country, int category, boolean drone,
                                 List<Loadout> options, String... aliases) {
        Aircraft aircraft = new Aircraft(key, name, country, category, drone, options);
        AIRCRAFT.put(key, aircraft);
        for (String alias : aliases) AIRCRAFT.put(alias, aircraft);
    }

    public static Aircraft lookup(String path) {
        if (path == null) return null;
        String key = path.toLowerCase(Locale.ROOT);
        int separator = key.indexOf(':');
        if (separator >= 0) key = key.substring(separator + 1);
        return EXCLUDED.contains(key) ? null : AIRCRAFT.get(key);
    }

    public static Aircraft identify(VehicleEntity vehicle) {
        ResourceLocation id = ForgeRegistries.ENTITY_TYPES.getKey(vehicle.m_6095_());
        return id == null ? null : lookup(id.toString());
    }

    public static boolean requiresHeavyRunway(String path) {
        if (path == null) return false;
        String key = path.toLowerCase(Locale.ROOT);
        int separator = key.indexOf(':');
        if (separator >= 0) key = key.substring(separator + 1);
        Aircraft aircraft = lookup(key);
        return "c130".equals(key) || "ac_130h".equals(key) || "ac130".equals(key) || "ac130u".equals(key)
                || (aircraft != null && aircraft.aircraftClass() == CLASS_BOMBER);
    }

    public static boolean requiresHeavyRunway(VehicleEntity vehicle) {
        ResourceLocation id = ForgeRegistries.ENTITY_TYPES.getKey(vehicle.m_6095_());
        return id != null && requiresHeavyRunway(id.m_135815_());
    }

    private AircraftCatalog() {}
}
