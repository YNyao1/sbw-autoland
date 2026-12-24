package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.List;

public class AutoLandCommand {
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.m_82127_("autoland")
                .then(Commands.m_82127_("kit").executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().m_81375_();
                    sp.m_36356_(new ItemStack(ModItems.LASER_DESIGNATOR.get()));
                    sp.m_36356_(new ItemStack(ModItems.TACTICAL_STRIKE_MAP.get()));
                    ctx.getSource().m_288197_(() -> Component.m_237113_(
                            "§a[SBW AutoLand] 已发放 §c激光目标指示器 §a+ §b战术空袭地图§a！（激光笔潜行+右键切换弹药，盘旋中右键或潜行+左键转火）"), false);
                    return 1;
                }))
                .then(Commands.m_82127_("abort").executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().m_230896_();
                    if(sp==null)return 0;
                    CasMissionManager.abortAll(sp);
                    return 1;
                }))
                .then(Commands.m_82127_("strike")
                        .then(Commands.m_82129_("x", DoubleArgumentType.doubleArg())
                                .then(Commands.m_82129_("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().m_81375_();
                                    double x = DoubleArgumentType.getDouble(ctx, "x");
                                    double z = DoubleArgumentType.getDouble(ctx, "z");
                                    CasMissionManager.requestStrike(sp, x, 80.0, z, true, CasMissionManager.STRIKE_PRECISION, 0, -1);
                                    return 1;
                                }).then(Commands.m_82127_("kuangbiao")
                                        .then(Commands.m_82129_("airport", IntegerArgumentType.integer(0)).executes(ctx -> {
                            ctx.getSource().m_81375_().m_213846_(Component.m_237113_("核任务仅支持调度台双确认"));
                            return 0;
                                        }))))))
                .then(Commands.m_82127_("rtb").executes(ctx ->
                        CasMissionManager.recall(ctx.getSource().m_81375_())))
                .then(Commands.m_82127_("clearcradles").executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().m_81375_();
                    net.minecraft.server.level.ServerLevel level = sp.m_284548_();
                    KuangbiaoNukeData data = KuangbiaoNukeData.get(level);
                    int before = data.cradles.size();
                    data.cradles.removeIf(c -> {
                        double dx = c.x - sp.m_20185_(), dy = c.y - sp.m_20186_(), dz = c.z - sp.m_20189_();
                        return dx * dx + dy * dy + dz * dz <= 64.0 * 64.0;
                    });
                    int removed = before - data.cradles.size();
                    if (removed > 0) {
                        data.m_77762_();
                        KuangbiaoNukeManager.broadcastSync(level);
                    }
                    ctx.getSource().m_288197_(() -> Component.m_237113_(
                            "§e[狂飙一号] 已清除周围 64 格内共 " + removed + " 台核弹保养托架。"), false);
                    return removed;
                }))
                .then(Commands.m_82127_("loadcargo").executes(ctx ->
                        AirdropManager.loadCargo(ctx.getSource().m_81375_())))
                .then(Commands.m_82127_("unloadcargo").executes(ctx ->
                        AirdropManager.unloadCargoGround(ctx.getSource().m_81375_())))
                .then(Commands.m_82127_("airdrop").executes(ctx ->
                        AirdropManager.triggerAirdrop(ctx.getSource().m_81375_())))
                .then(Commands.m_82127_("hatch")
                        .executes(ctx -> AirdropManager.toggleHatch(ctx.getSource().m_81375_()))
                        .then(Commands.m_82127_("open").executes(ctx ->
                                AirdropManager.setHatch(ctx.getSource().m_81375_(), true)))
                        .then(Commands.m_82127_("close").executes(ctx ->
                                AirdropManager.setHatch(ctx.getSource().m_81375_(), false))))
                .then(Commands.m_82127_("testdrop")
                        .then(Commands.m_82129_("mode", StringArgumentType.word()).executes(ctx ->
                                AirdropManager.testDrop(ctx.getSource().m_81375_(),
                                        StringArgumentType.getString(ctx, "mode")))))
                .then(Commands.m_82127_("calldrop")
                        .then(Commands.m_82127_("qrf")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().m_81375_();
                                    return AirdropSortieManager.requestAirdrop(sp, sp.m_20185_(), sp.m_20186_(), sp.m_20189_(),
                                            true, true, AirdropSortieManager.defaultAirbaseIndex(sp.m_20185_(), sp.m_20189_()));
                                })
                                .then(Commands.m_82129_("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.m_82129_("z", DoubleArgumentType.doubleArg()).executes(ctx ->
                                                AirdropSortieManager.requestAirdrop(ctx.getSource().m_81375_(),
                                                        DoubleArgumentType.getDouble(ctx, "x"), 70,
                                                        DoubleArgumentType.getDouble(ctx, "z"),
                                                        true, true, AirdropSortieManager.defaultAirbaseIndex(
                                                                DoubleArgumentType.getDouble(ctx, "x"),
                                                                DoubleArgumentType.getDouble(ctx, "z")))))))
                        .then(Commands.m_82127_("regular")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().m_81375_();
                                    return AirdropSortieManager.requestAirdrop(sp, sp.m_20185_(), sp.m_20186_(), sp.m_20189_(),
                                            true, false, AirdropSortieManager.defaultAirbaseIndex(sp.m_20185_(), sp.m_20189_()));
                                })
                                .then(Commands.m_82129_("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.m_82129_("z", DoubleArgumentType.doubleArg()).executes(ctx ->
                                                AirdropSortieManager.requestAirdrop(ctx.getSource().m_81375_(),
                                                        DoubleArgumentType.getDouble(ctx, "x"), 70,
                                                        DoubleArgumentType.getDouble(ctx, "z"),
                                                        true, false, AirdropSortieManager.defaultAirbaseIndex(
                                                                DoubleArgumentType.getDouble(ctx, "x"),
                                                                DoubleArgumentType.getDouble(ctx, "z"))))))))
                .then(Commands.m_82127_("abortdrop").executes(ctx ->
                        AirdropSortieManager.abortAll(ctx.getSource().m_81375_())))
                .then(Commands.m_82127_("cleartest").executes(ctx ->
                        AirdropManager.clearTestEntities(ctx.getSource().m_81375_())))
                .then(Commands.m_82127_("formation")
                        .then(Commands.m_82129_("x", DoubleArgumentType.doubleArg())
                                .then(Commands.m_82129_("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                                    CasMissionManager.requestFormation(ctx.getSource().m_81375_(),
                                            DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "z"), 0);
                                    return 1;
                                }))))
                .then(Commands.m_82127_("bomber")
                        .then(Commands.m_82129_("x", DoubleArgumentType.doubleArg())
                                .then(Commands.m_82129_("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                                    CasMissionManager.requestBomberFormation(ctx.getSource().m_81375_(),
                                            DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "z"), 0);
                                    return 1;
                                }))))
                .then(Commands.m_82127_("retarget")
                        .then(Commands.m_82129_("x", DoubleArgumentType.doubleArg())
                                .then(Commands.m_82129_("z", DoubleArgumentType.doubleArg()).executes(ctx ->
                                        CasMissionManager.retarget(ctx.getSource().m_81375_(),
                                                DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "z"))))))
                .then(Commands.m_82127_("list").executes(ctx -> {
                    List<AirportConfig.Airport> list = AirportConfig.getAirports();
                    ctx.getSource().m_288197_(() -> Component.m_237113_("§6[SBW AutoLand] 已配置机场 (" + list.size() + "):"), false);
                    for (int i = 0; i < list.size(); i++) {
                        AirportConfig.Airport a = list.get(i);
                        int idx = i;
                        for (AirportConfig.Airport.Runway r : a.runways()) {
                            ctx.getSource().m_288197_(() -> Component.m_237113_(
                                    String.format("§e[%d] §f%s %s §7(%.0f, %.0f, %.0f | 降落 %.0f° / 起飞 %.0f°)",
                                            idx, a.name, r.id, r.touchdownX, r.touchdownY, r.touchdownZ, r.headingYaw, r.takeoffYaw)), false);
                        }
                    }
                    return 1;
                }))
                .then(Commands.m_82127_("reload").executes(ctx -> {
                    if (ctx.getSource().m_81375_().m_9236_() instanceof net.minecraft.server.level.ServerLevel sl) {
                        AirportConfig.reloadForServer(sl.m_7654_());
                    }
                    ctx.getSource().m_288197_(() -> Component.m_237113_("§a[SBW AutoLand] 已重新加载机场配置，共 " + AirportConfig.getAirports().size() + " 座机场"), false);
                    return 1;
                }))
                .then(Commands.m_82127_("importlegacy").executes(ctx -> {
                    int n = AirportConfig.importLegacyConfig();
                    ctx.getSource().m_288197_(() -> Component.m_237113_("§a[SBW AutoLand] 已从全局配置导入 " + n + " 座机场，当前共 " + AirportConfig.getAirports().size() + " 座"), false);
                    return n;
                }))
                .then(Commands.m_82127_("delete").requires(src -> src.m_6761_(2))
                        .then(Commands.m_82129_("index", IntegerArgumentType.integer(0)).executes(ctx -> {
                            int idx = IntegerArgumentType.getInteger(ctx, "index");
                            AirportConfig.Airport removed = AirportConfig.removeAirport(idx);
                            if (removed == null) {
                                ctx.getSource().m_81352_(Component.m_237113_("§c[SBW AutoLand] 无效机场编号: " + idx + "（先用 /autoland list 查看编号）"));
                                return 0;
                            }
                            if (ctx.getSource().m_81373_() instanceof net.minecraft.server.level.ServerPlayer sp) {
                                AirportSurveyorItem.syncToClient(sp);
                            }
                            ctx.getSource().m_288197_(() -> Component.m_237113_("§e[SBW AutoLand] 已删除机场 [" + idx + "] " + removed.name + "，剩余 " + AirportConfig.getAirports().size() + " 座"), false);
                            return 1;
                        })))
                .then(Commands.m_82127_("survey")
                        .then(Commands.m_82127_("clear").executes(ctx -> {
                            AirportSurveyorItem.clearSession(ctx.getSource().m_81375_());
                            return 1;
                        }))
                        .then(Commands.m_82127_("undo").executes(ctx -> {
                            AirportSurveyorItem.undoLast(ctx.getSource().m_81375_());
                            return 1;
                        })))
                .then(Commands.m_82127_("testfield").requires(src -> src.m_6761_(2) && SbwAutoLandConfig.enableTestFieldCommands())
                        .executes(ctx -> TestFieldBuilder.build(ctx.getSource().m_81375_(), 340))
                        .then(Commands.m_82129_("length", IntegerArgumentType.integer(180, 450))
                                .executes(ctx -> TestFieldBuilder.build(ctx.getSource().m_81375_(),
                                        IntegerArgumentType.getInteger(ctx, "length"))))
                        .then(Commands.m_82127_("list")
                                .executes(ctx -> TestFieldBuilder.listPresets(ctx.getSource().m_81375_())))
                        .then(Commands.m_82127_("all")
                                .executes(ctx -> TestFieldBuilder.buildAllPresets(ctx.getSource().m_81375_())))
                        .then(Commands.m_82127_("hell")
                                .executes(ctx -> TestFieldBuilder.buildHellPresets(ctx.getSource().m_81375_())))
                        .then(Commands.m_82127_("dual")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "dual")))
                        .then(Commands.m_82127_("triple")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "triple")))
                        .then(Commands.m_82127_("cross")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "cross")))
                        .then(Commands.m_82127_("vee")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "vee")))
                        .then(Commands.m_82127_("scissors")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "scissors")))
                        .then(Commands.m_82127_("extreme")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "extreme")))
                        .then(Commands.m_82127_("crossing")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "crossing")))
                        .then(Commands.m_82127_("bowtie")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "bowtie")))
                        .then(Commands.m_82127_("labyrinth")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "labyrinth")))
                        .then(Commands.m_82127_("chaos")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "chaos")))
                        .then(Commands.m_82127_("comb")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "comb")))
                        .then(Commands.m_82127_("phantom")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().m_81375_(), "phantom"))))
                .then(Commands.m_82127_("extreme")
                        .executes(ctx -> {
                            boolean next = !RunwayTower.isExtremeMode();
                            RunwayTower.setExtremeMode(next);
                            NetworkHandler.broadcastExtremeMode(next);
                            ctx.getSource().m_288197_(() -> Component.m_237113_(next
                                    ? "§6[塔台调度] ⚡ 极限模式已开启（抬轮即放行 + 紧凑五边流水线）"
                                    : "§b[塔台调度] 已切回标准模式（18m 净空放行 + 稳妥五边间距）"), false);
                            return 1;
                        })
                        .then(Commands.m_82127_("on").executes(ctx -> {
                            RunwayTower.setExtremeMode(true);
                            NetworkHandler.broadcastExtremeMode(true);
                            ctx.getSource().m_288197_(() -> Component.m_237113_(
                                    "§6[塔台调度] ⚡ 极限模式已开启（抬轮即放行 + 紧凑五边流水线）"), false);
                            return 1;
                        }))
                        .then(Commands.m_82127_("off").executes(ctx -> {
                            RunwayTower.setExtremeMode(false);
                            NetworkHandler.broadcastExtremeMode(false);
                            ctx.getSource().m_288197_(() -> Component.m_237113_(
                                    "§b[塔台调度] 已切回标准模式（18m 净空放行 + 稳妥五边间距）"), false);
                            return 1;
                        })))
                .then(Commands.m_82127_("stop").executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().m_230896_();
                    if (sp != null && sp.m_20202_() instanceof VehicleEntity v) {
                        if(v.getNthEntity(0)!=sp || UnitRegistry.busy(v))return 0;
                        AutoLandController.stop(v, sp, false);
                    }
                    return 1;
                }))
                .then(Commands.m_82127_("add")
                        .then(Commands.m_82129_("name", StringArgumentType.greedyString()).executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().m_81375_();
                            String name = StringArgumentType.getString(ctx, "name");
                            AirportConfig.Airport ap = new AirportConfig.Airport(
                                    name,
                                    "runway",
                                    Math.round(sp.m_20185_()),
                                    Math.round(sp.m_20186_()),
                                    Math.round(sp.m_20189_()),
                                    sp.m_146908_(),
                                    250.0,
                                    Math.round(sp.m_20186_()) + 55.0,
                                    380.0,
                                    220.0,
                                    1
                            );
                            ap.takeoffYaw = sp.m_146908_();
                            AirportConfig.addAirport(ap);
                            ctx.getSource().m_288197_(() -> Component.m_237113_(
                                    String.format("§a[SBW AutoLand] 已录入跑道「%s」: (%.0f, %.0f, %.0f) 朝向 %.0f°",
                                            name, ap.touchdownX, ap.touchdownY, ap.touchdownZ, ap.headingYaw)), false);
                            return 1;
                        })))
        );
    }
}
