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
        dispatcher.register(Commands.literal("autoland")
                .then(Commands.literal("kit").executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                    sp.addItem(new ItemStack(ModItems.LASER_DESIGNATOR.get()));
                    sp.addItem(new ItemStack(ModItems.TACTICAL_STRIKE_MAP.get()));
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "§a[SBW AutoLand] 已发放 §c激光目标指示器 §a+ §b战术空袭地图§a！（激光笔潜行+右键切换弹药，盘旋中右键或潜行+左键转火）"), false);
                    return 1;
                }))
                .then(Commands.literal("abort").executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().getPlayer();
                    if(sp==null)return 0;
                    CasMissionManager.abortAll(sp);
                    return 1;
                }))
                .then(Commands.literal("strike")
                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    double x = DoubleArgumentType.getDouble(ctx, "x");
                                    double z = DoubleArgumentType.getDouble(ctx, "z");
                                    CasMissionManager.requestStrike(sp, x, 80.0, z, true, CasMissionManager.STRIKE_PRECISION, 0, -1);
                                    return 1;
                                }).then(Commands.literal("kuangbiao")
                                        .then(Commands.argument("airport", IntegerArgumentType.integer(0)).executes(ctx -> {
                            ctx.getSource().getPlayerOrException().sendSystemMessage(Component.literal("核任务仅支持调度台双确认"));
                            return 0;
                                        }))))))
                .then(Commands.literal("rtb").executes(ctx ->
                        CasMissionManager.recall(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("clearcradles").executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                    net.minecraft.server.level.ServerLevel level = sp.serverLevel();
                    KuangbiaoNukeData data = KuangbiaoNukeData.get(level);
                    int before = data.cradles.size();
                    data.cradles.removeIf(c -> {
                        double dx = c.x - sp.getX(), dy = c.y - sp.getY(), dz = c.z - sp.getZ();
                        return dx * dx + dy * dy + dz * dz <= 64.0 * 64.0;
                    });
                    int removed = before - data.cradles.size();
                    if (removed > 0) {
                        data.setDirty();
                        KuangbiaoNukeManager.broadcastSync(level);
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "§e[狂飙一号] 已清除周围 64 格内共 " + removed + " 台核弹保养托架。"), false);
                    return removed;
                }))
                .then(Commands.literal("loadcargo").executes(ctx ->
                        AirdropManager.loadCargo(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("unloadcargo").executes(ctx ->
                        AirdropManager.unloadCargoGround(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("airdrop").executes(ctx ->
                        AirdropManager.triggerAirdrop(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("hatch")
                        .executes(ctx -> AirdropManager.toggleHatch(ctx.getSource().getPlayerOrException()))
                        .then(Commands.literal("open").executes(ctx ->
                                AirdropManager.setHatch(ctx.getSource().getPlayerOrException(), true)))
                        .then(Commands.literal("close").executes(ctx ->
                                AirdropManager.setHatch(ctx.getSource().getPlayerOrException(), false))))
                .then(Commands.literal("testdrop")
                        .then(Commands.argument("mode", StringArgumentType.word()).executes(ctx ->
                                AirdropManager.testDrop(ctx.getSource().getPlayerOrException(),
                                        StringArgumentType.getString(ctx, "mode")))))
                .then(Commands.literal("calldrop")
                        .then(Commands.literal("qrf")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    return AirdropSortieManager.requestAirdrop(sp, sp.getX(), sp.getY(), sp.getZ(),
                                            true, true, AirdropSortieManager.defaultAirbaseIndex(sp.getX(), sp.getZ()));
                                })
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx ->
                                                AirdropSortieManager.requestAirdrop(ctx.getSource().getPlayerOrException(),
                                                        DoubleArgumentType.getDouble(ctx, "x"), 70,
                                                        DoubleArgumentType.getDouble(ctx, "z"),
                                                        true, true, AirdropSortieManager.defaultAirbaseIndex(
                                                                DoubleArgumentType.getDouble(ctx, "x"),
                                                                DoubleArgumentType.getDouble(ctx, "z")))))))
                        .then(Commands.literal("regular")
                                .executes(ctx -> {
                                    ServerPlayer sp = ctx.getSource().getPlayerOrException();
                                    return AirdropSortieManager.requestAirdrop(sp, sp.getX(), sp.getY(), sp.getZ(),
                                            true, false, AirdropSortieManager.defaultAirbaseIndex(sp.getX(), sp.getZ()));
                                })
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx ->
                                                AirdropSortieManager.requestAirdrop(ctx.getSource().getPlayerOrException(),
                                                        DoubleArgumentType.getDouble(ctx, "x"), 70,
                                                        DoubleArgumentType.getDouble(ctx, "z"),
                                                        true, false, AirdropSortieManager.defaultAirbaseIndex(
                                                                DoubleArgumentType.getDouble(ctx, "x"),
                                                                DoubleArgumentType.getDouble(ctx, "z"))))))))
                .then(Commands.literal("abortdrop").executes(ctx ->
                        AirdropSortieManager.abortAll(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("cleartest").executes(ctx ->
                        AirdropManager.clearTestEntities(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("formation")
                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                                    CasMissionManager.requestFormation(ctx.getSource().getPlayerOrException(),
                                            DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "z"), 0);
                                    return 1;
                                }))))
                .then(Commands.literal("bomber")
                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx -> {
                                    CasMissionManager.requestBomberFormation(ctx.getSource().getPlayerOrException(),
                                            DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "z"), 0);
                                    return 1;
                                }))))
                .then(Commands.literal("retarget")
                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("z", DoubleArgumentType.doubleArg()).executes(ctx ->
                                        CasMissionManager.retarget(ctx.getSource().getPlayerOrException(),
                                                DoubleArgumentType.getDouble(ctx, "x"), DoubleArgumentType.getDouble(ctx, "z"))))))
                .then(Commands.literal("list").executes(ctx -> {
                    List<AirportConfig.Airport> list = AirportConfig.getAirports();
                    ctx.getSource().sendSuccess(() -> Component.literal("§6[SBW AutoLand] 已配置机场 (" + list.size() + "):"), false);
                    for (int i = 0; i < list.size(); i++) {
                        AirportConfig.Airport a = list.get(i);
                        int idx = i;
                        for (AirportConfig.Airport.Runway r : a.runways()) {
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    String.format("§e[%d] §f%s %s §7(%.0f, %.0f, %.0f | 降落 %.0f° / 起飞 %.0f°)",
                                            idx, a.name, r.id, r.touchdownX, r.touchdownY, r.touchdownZ, r.headingYaw, r.takeoffYaw)), false);
                        }
                    }
                    return 1;
                }))
                .then(Commands.literal("reload").executes(ctx -> {
                    if (ctx.getSource().getPlayerOrException().level() instanceof net.minecraft.server.level.ServerLevel sl) {
                        AirportConfig.reloadForServer(sl.getServer());
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("§a[SBW AutoLand] 已重新加载机场配置，共 " + AirportConfig.getAirports().size() + " 座机场"), false);
                    return 1;
                }))
                .then(Commands.literal("importlegacy").executes(ctx -> {
                    int n = AirportConfig.importLegacyConfig();
                    ctx.getSource().sendSuccess(() -> Component.literal("§a[SBW AutoLand] 已从全局配置导入 " + n + " 座机场，当前共 " + AirportConfig.getAirports().size() + " 座"), false);
                    return n;
                }))
                .then(Commands.literal("delete").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("index", IntegerArgumentType.integer(0)).executes(ctx -> {
                            int idx = IntegerArgumentType.getInteger(ctx, "index");
                            AirportConfig.Airport removed = AirportConfig.removeAirport(idx);
                            if (removed == null) {
                                ctx.getSource().sendFailure(Component.literal("§c[SBW AutoLand] 无效机场编号: " + idx + "（先用 /autoland list 查看编号）"));
                                return 0;
                            }
                            if (ctx.getSource().getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) {
                                AirportSurveyorItem.syncToClient(sp);
                            }
                            ctx.getSource().sendSuccess(() -> Component.literal("§e[SBW AutoLand] 已删除机场 [" + idx + "] " + removed.name + "，剩余 " + AirportConfig.getAirports().size() + " 座"), false);
                            return 1;
                        })))
                .then(Commands.literal("survey")
                        .then(Commands.literal("clear").executes(ctx -> {
                            AirportSurveyorItem.clearSession(ctx.getSource().getPlayerOrException());
                            return 1;
                        }))
                        .then(Commands.literal("undo").executes(ctx -> {
                            AirportSurveyorItem.undoLast(ctx.getSource().getPlayerOrException());
                            return 1;
                        })))
                .then(Commands.literal("testfield").requires(src -> src.hasPermission(2) && SbwAutoLandConfig.enableTestFieldCommands())
                        .executes(ctx -> TestFieldBuilder.build(ctx.getSource().getPlayerOrException(), 340))
                        .then(Commands.argument("length", IntegerArgumentType.integer(180, 450))
                                .executes(ctx -> TestFieldBuilder.build(ctx.getSource().getPlayerOrException(),
                                        IntegerArgumentType.getInteger(ctx, "length"))))
                        .then(Commands.literal("list")
                                .executes(ctx -> TestFieldBuilder.listPresets(ctx.getSource().getPlayerOrException())))
                        .then(Commands.literal("all")
                                .executes(ctx -> TestFieldBuilder.buildAllPresets(ctx.getSource().getPlayerOrException())))
                        .then(Commands.literal("hell")
                                .executes(ctx -> TestFieldBuilder.buildHellPresets(ctx.getSource().getPlayerOrException())))
                        .then(Commands.literal("dual")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "dual")))
                        .then(Commands.literal("triple")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "triple")))
                        .then(Commands.literal("cross")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "cross")))
                        .then(Commands.literal("vee")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "vee")))
                        .then(Commands.literal("scissors")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "scissors")))
                        .then(Commands.literal("extreme")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "extreme")))
                        .then(Commands.literal("crossing")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "crossing")))
                        .then(Commands.literal("bowtie")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "bowtie")))
                        .then(Commands.literal("labyrinth")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "labyrinth")))
                        .then(Commands.literal("chaos")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "chaos")))
                        .then(Commands.literal("comb")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "comb")))
                        .then(Commands.literal("phantom")
                                .executes(ctx -> TestFieldBuilder.buildPreset(ctx.getSource().getPlayerOrException(), "phantom"))))
                .then(Commands.literal("extreme")
                        .executes(ctx -> {
                            boolean next = !RunwayTower.isExtremeMode();
                            RunwayTower.setExtremeMode(next);
                            NetworkHandler.broadcastExtremeMode(next);
                            ctx.getSource().sendSuccess(() -> Component.literal(next
                                    ? "§6[塔台调度] ⚡ 极限模式已开启（抬轮即放行 + 紧凑五边流水线）"
                                    : "§b[塔台调度] 已切回标准模式（18m 净空放行 + 稳妥五边间距）"), false);
                            return 1;
                        })
                        .then(Commands.literal("on").executes(ctx -> {
                            RunwayTower.setExtremeMode(true);
                            NetworkHandler.broadcastExtremeMode(true);
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    "§6[塔台调度] ⚡ 极限模式已开启（抬轮即放行 + 紧凑五边流水线）"), false);
                            return 1;
                        }))
                        .then(Commands.literal("off").executes(ctx -> {
                            RunwayTower.setExtremeMode(false);
                            NetworkHandler.broadcastExtremeMode(false);
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    "§b[塔台调度] 已切回标准模式（18m 净空放行 + 稳妥五边间距）"), false);
                            return 1;
                        })))
                .then(Commands.literal("stop").executes(ctx -> {
                    ServerPlayer sp = ctx.getSource().getPlayer();
                    if (sp != null && sp.getVehicle() instanceof VehicleEntity v) {
                        if(v.getNthEntity(0)!=sp || UnitRegistry.busy(v))return 0;
                        AutoLandController.stop(v, sp, false);
                    }
                    return 1;
                }))
                .then(Commands.literal("add")
                        .then(Commands.argument("name", StringArgumentType.greedyString()).executes(ctx -> {
                            ServerPlayer sp = ctx.getSource().getPlayerOrException();
                            String name = StringArgumentType.getString(ctx, "name");
                            AirportConfig.Airport ap = new AirportConfig.Airport(
                                    name,
                                    "runway",
                                    Math.round(sp.getX()),
                                    Math.round(sp.getY()),
                                    Math.round(sp.getZ()),
                                    sp.getYRot(),
                                    250.0,
                                    Math.round(sp.getY()) + 55.0,
                                    380.0,
                                    220.0,
                                    1
                            );
                            ap.takeoffYaw = sp.getYRot();
                            AirportConfig.addAirport(ap);
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    String.format("§a[SBW AutoLand] 已录入跑道「%s」: (%.0f, %.0f, %.0f) 朝向 %.0f°",
                                            name, ap.touchdownX, ap.touchdownY, ap.touchdownZ, ap.headingYaw)), false);
                            return 1;
                        })))
        );
    }
}
