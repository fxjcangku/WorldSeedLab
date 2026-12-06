package io.github.fxjcangku.worldseedlab.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.fxjcangku.worldseedlab.client.probe.AutoDesertFootprintController;
import io.github.fxjcangku.worldseedlab.client.probe.ClientDesertFootprintCaptureController;
import io.github.fxjcangku.worldseedlab.client.probe.ClientQuartCaptureController;
import io.github.fxjcangku.worldseedlab.client.probe.ClientStrataGradientProbe;
import io.github.fxjcangku.worldseedlab.client.probe.WorldProbeController;
import io.github.fxjcangku.worldseedlab.client.ui.WslAuroraCommandDisplay;
import io.github.fxjcangku.worldseedlab.client.ui.WslCommandDisplay;
import io.github.fxjcangku.worldseedlab.client.web.LocalLoopbackWebBridge;
import io.github.fxjcangku.worldseedlab.core.BootstrapCheck;
import io.github.fxjcangku.worldseedlab.core.evidence.AgentForensicRecorder;
import io.github.fxjcangku.worldseedlab.core.solver.CustomDatapackPresetCatalog;
import io.github.fxjcangku.worldseedlab.core.solver.CustomWorldgenSeedCracker;
import io.github.fxjcangku.worldseedlab.core.solver.P53MasterSeedAndSpawnerEngine;
import io.github.fxjcangku.worldseedlab.core.solver.ServerWorldgenIntelligenceEngine;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * WorldSeedLab Client Entrypoint for Minecraft 26.2 and 26.3
 */
public final class WorldSeedLabClient implements ClientModInitializer {
	private static final Logger LOGGER = LoggerFactory.getLogger("WorldSeedLab");
	private static final List<String> CHINESE_TAB_PINS = List.of(
		"村庄", "神殿", "沙漠神殿", "丛林神庙", "雪屋", "女巫小屋", "前哨站",
		"沉船", "海底废墟", "传送门", "海底神殿", "府邸", "古城", "古迹废墟",
		"试炼", "堡垒", "猪灵堡垒", "末地城", "末地柱"
	);

	private WorldProbeController probe;
	private ClientQuartCaptureController quart;
	private ClientDesertFootprintCaptureController footprint;
	private AutoDesertFootprintController automatic;
	private ClientStrataGradientProbe strataProbe;
	private LocalLoopbackWebBridge webBridge;
	private AgentForensicRecorder forensicRecorder;
	private Path presetPacksDir;
	private volatile boolean fieldRunActive = false;
	private RequestedScreen requestedScreen;
	private int clientTicks;

	private enum RequestedScreen {
		DASHBOARD,
		MAP,
		COMMAND_CENTER
	}

	@Override
	public void onInitializeClient() {
		String gameVersion = FabricLoader.getInstance().getModContainer("minecraft")
			.map(container -> container.getMetadata().getVersion().getFriendlyString())
			.orElse("unknown");
		BootstrapCheck.Report check = BootstrapCheck.inspect(Runtime.version().feature(), gameVersion);
		if (!check.ok()) {
			throw new IllegalStateException("WorldSeedLab bootstrap rejected " + check.message());
		}

		Path wslConfigRoot = FabricLoader.getInstance().getConfigDir().resolve("worldseedlab");
		presetPacksDir = wslConfigRoot.resolve("preset-packs");
		try {
			Files.createDirectories(presetPacksDir);
		} catch (Exception ignored) {}

		probe = new WorldProbeController(wslConfigRoot, gameVersion, LOGGER);
		quart = new ClientQuartCaptureController(probe, gameVersion);
		footprint = new ClientDesertFootprintCaptureController(probe, gameVersion);
		automatic = new AutoDesertFootprintController(probe, gameVersion);
		strataProbe = new ClientStrataGradientProbe();
		webBridge = new LocalLoopbackWebBridge(probe, strataProbe);
		forensicRecorder = new AgentForensicRecorder(wslConfigRoot, gameVersion);

		PlatformScreens.registerAutomatic(automatic);
		KeyMapping.Category category = KeyMapping.Category.register(
			Identifier.fromNamespaceAndPath("worldseedlab", "general"));
		KeyMapping panelKey = KeyMappingHelper.registerKeyMapping(
			new KeyMapping("key.worldseedlab.panel", InputConstants.KEY_F8, category));
		KeyMapping cmdCenterKey = KeyMappingHelper.registerKeyMapping(
			new KeyMapping("key.worldseedlab.cmd_center", InputConstants.KEY_F9, category));

		ClientTickEvents.END_CLIENT_TICK.register(minecraft -> {
			while (panelKey.consumeClick()) {
				if (minecraft.player != null) {
					requestedScreen = RequestedScreen.DASHBOARD;
				}
			}
			while (cmdCenterKey.consumeClick()) {
				if (minecraft.player != null) {
					requestedScreen = RequestedScreen.COMMAND_CENTER;
				}
			}
			openRequestedScreen(minecraft);
			probe.tick(minecraft);
			quart.tick(minecraft);
			footprint.tick(minecraft);
			automatic.tick(minecraft);
			int ticks = ++clientTicks;
			if ((ticks & 15) == 0) {
				webBridge.updateAccessSnapshot(probe.mapAccess(minecraft));
			}
			if ((fieldRunActive || forensicRecorder.isRecording()) && (ticks % 80 == 0)) {
				probe.mapAccess(minecraft).ifPresent(acc -> strataProbe.autoTickSample(minecraft, acc));
			}
		});

		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			requestedScreen = null;
			fieldRunActive = false;
			webBridge.stop();
			strataProbe.clear();
			automatic.onClientStopping();
			quart.clear("客户端退出 未导出的手动群系样本已丢弃");
			footprint.clear("客户端退出 未导出的建筑轮廓已丢弃");
			probe.onClientStopping();
		});

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
			var mark = ClientCommands.literal("mark");
			for (var structure : WorldProbeController.structureCatalog().entrySet()) {
				String alias = structure.getKey();
				mark.then(ClientCommands.literal(alias).executes(context -> {
					probe.markStructureByAlias(Minecraft.getInstance(), alias);
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "手动结构标记 非天然起点", probe.status());
					return 1;
				}));
			}

			var quartCmd = ClientCommands.literal("quart")
				.executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "群系独立取样", quart.status());
					return 1;
				})
				.then(ClientCommands.literal("sample").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "群系独立取样", quart.sample(Minecraft.getInstance()));
					return 1;
				}))
				.then(ClientCommands.literal("export").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "群系样本导出", quart.export(Minecraft.getInstance()));
					return 1;
				}))
				.then(ClientCommands.literal("clear").executes(context -> {
					quart.clear("用户清空独立quart观测");
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "群系样本", quart.status());
					return 1;
				}));

			var footprintCmd = ClientCommands.literal("footprint")
				.executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "沙漠神殿手动完整轮廓", footprint.status());
					return 1;
				})
				.then(ClientCommands.literal("first").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "手动轮廓 第一个角", footprint.first(Minecraft.getInstance()));
					return 1;
				}))
				.then(ClientCommands.literal("second").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "手动轮廓 第二个角", footprint.second(Minecraft.getInstance()));
					return 1;
				}))
				.then(ClientCommands.literal("export").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "手动轮廓导出", footprint.export(Minecraft.getInstance()));
					return 1;
				}))
				.then(ClientCommands.literal("clear").executes(context -> {
					footprint.clear("用户取消手动轮廓取证");
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "手动轮廓", footprint.status());
					return 1;
				}));

			var autoCmd = ClientCommands.literal("auto")
				.executes(context -> {
					WslCommandDisplay.auto(context.getSource()::sendFeedback, automatic, probe);
					return 1;
				})
				.then(ClientCommands.literal("on").executes(context -> {
					String result = automatic.start(Minecraft.getInstance());
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "一键自动取证 授权结果", result);
					WslCommandDisplay.auto(context.getSource()::sendFeedback, automatic, probe);
					return 1;
				}))
				.then(ClientCommands.literal("off").executes(context -> {
					String result = automatic.stop("用户主动停止自动取证 已接收证据继续落盘");
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "自动取证 安全停止", result);
					WslCommandDisplay.auto(context.getSource()::sendFeedback, automatic, probe);
					return 1;
				}))
				.then(ClientCommands.literal("status").executes(context -> {
					WslCommandDisplay.auto(context.getSource()::sendFeedback, automatic, probe);
					return 1;
				}));

			var webCmd = ClientCommands.literal("web")
				.executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "本机液态玻璃实时地图", webBridge.status());
					return 1;
				})
				.then(ClientCommands.literal("on").executes(context -> {
					webBridge.updateAccessSnapshot(probe.mapAccess(Minecraft.getInstance()));
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "本机液态玻璃实时地图 启动", webBridge.start(28765));
					return 1;
				}))
				.then(ClientCommands.literal("off").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "本机液态玻璃实时地图 关闭", webBridge.stop());
					return 1;
				}))
				.then(ClientCommands.literal("status").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "本机液态玻璃实时地图", webBridge.status());
					return 1;
				}));

			var strataCmd = ClientCommands.literal("strata")
				.executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback,
						"多通道岩层采样", "当前缓存总点数 " + strataProbe.totalSamplesCount()
							+ " 通道数 " + strataProbe.allChannelSnapshots().size());
					return 1;
				})
				.then(ClientCommands.literal("sample").executes(context -> runSmartStrata(context.getSource())))
				.then(ClientCommands.literal("clear").executes(context -> {
					strataProbe.clear();
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "多通道岩层采样", "已清空全部维度岩层缓存");
					return 1;
				}));

			var spVerifyCmd = ClientCommands.literal("sp-verify")
				.then(ClientCommands.argument("knownSeed", LongArgumentType.longArg()).executes(context -> {
					long expectedSeed = LongArgumentType.getLong(context, "knownSeed");
					var allChans = strataProbe.allChannelSnapshots();
					List<P53MasterSeedAndSpawnerEngine.MultiGradientSample> multi = new ArrayList<>();
					for (var e : allChans.entrySet()) {
						var ch = e.getKey();
						for (var s : e.getValue()) {
							multi.add(new P53MasterSeedAndSpawnerEngine.MultiGradientSample(
								ch.gradientId(), ch.anchorFullY(), ch.anchorZeroY(),
								s.x(), s.y(), s.z(), s.isGradientBlock()
							));
						}
					}
					if (multi.size() < 48) {
						WslCommandDisplay.notice(context.getSource()::sendFeedback,
							"单人盲测校验 样本不足",
							"请先执行一次 /wsl 采样 或 /wsl cy 系统将自动同采基岩与深板岩样本");
						return 1;
					}
					long low48 = expectedSeed & CustomWorldgenSeedCracker.MASK_48;
					WslCommandDisplay.notice(context.getSource()::sendFeedback,
						"多通道抗噪单人盲测 后台启动",
						"正在对 " + multi.size() + " 个多通道岩层点运行正交融合盲筛");

					CompletableFuture.supplyAsync(() ->
						P53MasterSeedAndSpawnerEngine.crackHigh16MultiGradientOrthogonal(low48, multi, 0.04)
					).thenAccept(res -> Minecraft.getInstance().execute(() -> {
						boolean top1Hit = (res.bestWorldSeed64() == expectedSeed);
						Minecraft mcNow = Minecraft.getInstance();
						String wf = probe.mapAccess(mcNow).map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");
						String dm = probe.mapAccess(mcNow).map(WorldProbeController.MapAccess::dimension).orElse("unknown");
						forensicRecorder.recordSingleplayerVerify(
							dm, wf, multi.size(), res.confidentUnique() ? 1 : 2,
							top1Hit, res.confidentUnique() ? "P54_MULTI_GRADIENT_UNIQUE" : "P54_SHORTLIST"
						);
						String summary = "结果 " + (top1Hit ? "精确命中" : "未命中")
							+ " 校准后验 " + "%.4f".formatted(res.calibratedPosterior())
							+ " 平坦基岩拦截 " + res.flatBedrockPluginDetected()
							+ " 优势 " + "%.2f".formatted(res.marginNats());
						WslCommandDisplay.notice(context.getSource()::sendFeedback, "单人盲测结果", summary);
					}));
					return 1;
				}));

			var traceCmd = ClientCommands.literal("trace")
				.executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback,
						"取证黑匣子",
						(forensicRecorder.isRecording() ? "录制中" : "未开启") + " 已缓存事件 " + forensicRecorder.bufferedCount());
					return 1;
				})
				.then(ClientCommands.literal("on").executes(context -> runFieldStart(context.getSource())))
				.then(ClientCommands.literal("off").executes(context -> {
					fieldRunActive = false;
					Minecraft mc = Minecraft.getInstance();
					String dim = probe.mapAccess(mc).map(WorldProbeController.MapAccess::dimension).orElse("unknown");
					String wf = probe.mapAccess(mc).map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");
					WslCommandDisplay.notice(context.getSource()::sendFeedback,
						"取证黑匣子 停止", forensicRecorder.stop(mc.hasSingleplayerServer(), dim, wf));
					return 1;
				}))
				.then(ClientCommands.literal("snapshot").executes(context -> {
					recordLiveCoverageSnapshot();
					WslCommandDisplay.notice(context.getSource()::sendFeedback,
						"取证黑匣子 快照", "已打点当前维度覆盖率与群系快照 共 " + forensicRecorder.bufferedCount() + " 条");
					return 1;
				}))
				.then(ClientCommands.literal("note")
					.then(ClientCommands.argument("memo", StringArgumentType.greedyString()).executes(context ->
						runNote(context.getSource(), StringArgumentType.getString(context, "memo")))))
				.then(ClientCommands.literal("dump").executes(context -> runFieldFinish(context.getSource())));

			var intelCmd = ClientCommands.literal("intel").executes(context -> runServerDiagnostic(context.getSource()));

			var fieldCmd = ClientCommands.literal("field")
				.executes(context -> {
					WslAuroraCommandDisplay.sendStyledHelp(context.getSource()::sendFeedback);
					return 1;
				})
				.then(ClientCommands.literal("start").executes(context -> runFieldStart(context.getSource())))
				.then(buildPinSubtree("mark"))
				.then(ClientCommands.literal("bedrock").executes(context -> {
					Minecraft mc = Minecraft.getInstance();
					String msg = probe.mapAccess(mc)
						.map(acc -> strataProbe.sampleAroundPlayer(mc, acc))
						.orElse("请先进入世界后再执行基岩采样");
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "四层抗洞穴基岩采样", msg);
					return 1;
				}))
				.then(ClientCommands.literal("deepslate").executes(context -> {
					Minecraft mc = Minecraft.getInstance();
					String msg = probe.mapAccess(mc)
						.map(acc -> strataProbe.sampleDeepslateAroundPlayer(mc, acc))
						.orElse("请先进入世界后再执行深板岩采样");
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "洞穴防混淆深板岩采样", msg);
					return 1;
				}))
				.then(ClientCommands.literal("finish").executes(context -> runFieldFinish(context.getSource())));

			var wslRoot = ClientCommands.literal("wsl")
				.executes(context -> {
					requestedScreen = RequestedScreen.COMMAND_CENTER;
					return 1;
				})
				.then(ClientCommands.literal("开始").executes(context -> runFieldStart(context.getSource())))
				.then(ClientCommands.literal("ks").executes(context -> runFieldStart(context.getSource())))
				.then(buildPinSubtree("记"))
				.then(buildPinSubtree("j"))
				.then(ClientCommands.literal("采样").executes(context -> runSmartStrata(context.getSource())))
				.then(ClientCommands.literal("cy").executes(context -> runSmartStrata(context.getSource())))
				.then(ClientCommands.literal("导出").executes(context -> runFieldFinish(context.getSource())))
				.then(ClientCommands.literal("dc").executes(context -> runFieldFinish(context.getSource())))
				.then(ClientCommands.literal("面板").executes(context -> {
					requestedScreen = RequestedScreen.COMMAND_CENTER;
					return 1;
				}))
				.then(ClientCommands.literal("mb").executes(context -> {
					requestedScreen = RequestedScreen.COMMAND_CENTER;
					return 1;
				}))
				.then(ClientCommands.literal("诊断").executes(context -> runServerDiagnostic(context.getSource())))
				.then(ClientCommands.literal("zd").executes(context -> runServerDiagnostic(context.getSource())))
				.then(ClientCommands.literal("副屏").executes(context -> toggleWebBridge(context.getSource())))
				.then(ClientCommands.literal("fp").executes(context -> toggleWebBridge(context.getSource())))
				.then(ClientCommands.literal("地图").executes(context -> {
					requestedScreen = RequestedScreen.MAP;
					return 1;
				}))
				.then(ClientCommands.literal("dt").executes(context -> {
					requestedScreen = RequestedScreen.MAP;
					return 1;
				}))
				.then(ClientCommands.literal("纪元").executes(context -> {
					strataProbe.clear();
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "新建隔离周目", probe.newWorldEpoch(Minecraft.getInstance()));
					return 1;
				}))
				.then(ClientCommands.literal("jy").executes(context -> {
					strataProbe.clear();
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "新建隔离周目", probe.newWorldEpoch(Minecraft.getInstance()));
					return 1;
				}))
				.then(ClientCommands.literal("状态").executes(context -> {
					WslCommandDisplay.general(context.getSource()::sendFeedback, probe, automatic);
					return 1;
				}))
				.then(ClientCommands.literal("zt").executes(context -> {
					WslCommandDisplay.general(context.getSource()::sendFeedback, probe, automatic);
					return 1;
				}))
				.then(ClientCommands.literal("帮助").executes(context -> {
					WslAuroraCommandDisplay.sendStyledHelp(context.getSource()::sendFeedback);
					return 1;
				}))
				.then(ClientCommands.literal("bz").executes(context -> {
					WslAuroraCommandDisplay.sendStyledHelp(context.getSource()::sendFeedback);
					return 1;
				}))
				.then(ClientCommands.literal("备注")
					.then(ClientCommands.argument("memo", StringArgumentType.greedyString()).executes(context ->
						runNote(context.getSource(), StringArgumentType.getString(context, "memo")))))
				.then(ClientCommands.literal("gui").executes(context -> {
					requestedScreen = RequestedScreen.DASHBOARD;
					return 1;
				}))
				.then(ClientCommands.literal("cmd").executes(context -> {
					requestedScreen = RequestedScreen.COMMAND_CENTER;
					return 1;
				}))
				.then(ClientCommands.literal("help").executes(context -> {
					WslAuroraCommandDisplay.sendStyledHelp(context.getSource()::sendFeedback);
					return 1;
				}))
				.then(ClientCommands.literal("map").executes(context -> {
					requestedScreen = RequestedScreen.MAP;
					return 1;
				}))
				.then(ClientCommands.literal("status").executes(context -> {
					WslCommandDisplay.general(context.getSource()::sendFeedback, probe, automatic);
					return 1;
				}))
				.then(ClientCommands.literal("epoch")
					.executes(context -> {
						WslCommandDisplay.notice(context.getSource()::sendFeedback, "当前世界纪元", probe.worldEpochStatus(Minecraft.getInstance()));
						return 1;
					})
					.then(ClientCommands.literal("new").executes(context -> {
						strataProbe.clear();
						WslCommandDisplay.notice(context.getSource()::sendFeedback, "创建新世界纪元", probe.newWorldEpoch(Minecraft.getInstance()));
						return 1;
					})))
				.then(ClientCommands.literal("report").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "研究报告导出", probe.exportReport());
					return 1;
				}))
				.then(ClientCommands.literal("path").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "本机证据路径", probe.dataRoot().toAbsolutePath().toString());
					return 1;
				}))
				.then(mark)
				.then(quartCmd)
				.then(footprintCmd)
				.then(autoCmd)
				.then(webCmd)
				.then(strataCmd)
				.then(spVerifyCmd)
				.then(traceCmd)
				.then(intelCmd)
				.then(fieldCmd)
				.then(ClientCommands.literal("marks").executes(context -> {
					WslCommandDisplay.notice(context.getSource()::sendFeedback,
						"可手动标记类型",
						String.join(" ", WorldProbeController.structureCatalog().keySet().stream().sorted().toList()));
					return 1;
				}))
				.then(ClientCommands.literal("detail").executes(context -> {
					probe.changeSettings(probe.settings().nextDetailMode());
					WslCommandDisplay.notice(context.getSource()::sendFeedback,
						"自定义地形详情档位",
						probe.settings().detailMode().chineseLabel() + " " + probe.status());
					return 1;
				}))
				.then(ClientCommands.literal("structures")
					.executes(context -> {
						WslCommandDisplay.structures(context.getSource()::sendFeedback, probe);
						return 1;
					})
					.then(ClientCommands.literal("on").executes(context -> {
						WslCommandDisplay.notice(context.getSource()::sendFeedback, "结构材料扫描", probe.setStructureScanning(true));
						WslCommandDisplay.structures(context.getSource()::sendFeedback, probe);
						return 1;
					}))
					.then(ClientCommands.literal("off").executes(context -> {
						WslCommandDisplay.notice(context.getSource()::sendFeedback, "结构材料扫描", probe.setStructureScanning(false));
						WslCommandDisplay.structures(context.getSource()::sendFeedback, probe);
						return 1;
					})))
				.then(ClientCommands.literal("about").executes(context -> {
					WslCommandDisplay.help(context.getSource()::sendFeedback);
					return 1;
				}));

			dispatcher.register(wslRoot);

			dispatcher.register(ClientCommands.literal("种子")
				.executes(context -> {
					requestedScreen = RequestedScreen.COMMAND_CENTER;
					return 1;
				})
				.then(ClientCommands.literal("开始").executes(context -> runFieldStart(context.getSource())))
				.then(buildPinSubtree("记"))
				.then(ClientCommands.literal("采样").executes(context -> runSmartStrata(context.getSource())))
				.then(ClientCommands.literal("导出").executes(context -> runFieldFinish(context.getSource())))
				.then(ClientCommands.literal("面板").executes(context -> {
					requestedScreen = RequestedScreen.COMMAND_CENTER;
					return 1;
				}))
				.then(ClientCommands.literal("诊断").executes(context -> runServerDiagnostic(context.getSource())))
				.then(ClientCommands.literal("副屏").executes(context -> toggleWebBridge(context.getSource())))
				.then(ClientCommands.literal("地图").executes(context -> {
					requestedScreen = RequestedScreen.MAP;
					return 1;
				}))
				.then(ClientCommands.literal("纪元").executes(context -> {
					strataProbe.clear();
					WslCommandDisplay.notice(context.getSource()::sendFeedback, "新建隔离周目", probe.newWorldEpoch(Minecraft.getInstance()));
					return 1;
				}))
				.then(ClientCommands.literal("状态").executes(context -> {
					WslCommandDisplay.general(context.getSource()::sendFeedback, probe, automatic);
					return 1;
				}))
				.then(ClientCommands.literal("帮助").executes(context -> {
					WslAuroraCommandDisplay.sendStyledHelp(context.getSource()::sendFeedback);
					return 1;
				}))
				.then(ClientCommands.literal("备注")
					.then(ClientCommands.argument("memo", StringArgumentType.greedyString()).executes(context ->
						runNote(context.getSource(), StringArgumentType.getString(context, "memo"))))));
		});
		LOGGER.info("WorldSeedLab P1 ready for Minecraft {} biome capture disabled until manual activation", gameVersion);
	}

	private void openRequestedScreen(Minecraft minecraft) {
		RequestedScreen target = requestedScreen;
		requestedScreen = null;
		if (target == null || minecraft.player == null) {
			return;
		}
		switch (target) {
			case DASHBOARD -> PlatformScreens.open(minecraft, probe, automatic);
			case MAP -> PlatformScreens.openMap(minecraft, probe);
			case COMMAND_CENTER -> PlatformScreens.openCommandCenter(
				minecraft, probe, automatic, strataProbe, webBridge, forensicRecorder);
		}
	}

	private LiteralArgumentBuilder<FabricClientCommandSource> buildPinSubtree(String literalName) {
		var node = ClientCommands.literal(literalName);
		for (String presetCn : CHINESE_TAB_PINS) {
			node.then(ClientCommands.literal(presetCn).executes(context ->
				runFieldPin(context.getSource(), presetCn)));
		}
		node.then(ClientCommands.argument("label", StringArgumentType.greedyString()).executes(context ->
			runFieldPin(context.getSource(), StringArgumentType.getString(context, "label"))));
		return node;
	}

	private int runFieldStart(FabricClientCommandSource source) {
		Minecraft mc = Minecraft.getInstance();
		this.fieldRunActive = true;
		boolean sp = mc.hasSingleplayerServer();
		var optAcc = probe.mapAccess(mc);
		String dim = optAcc.map(WorldProbeController.MapAccess::dimension).orElse("unknown");
		String wf = optAcc.map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");
		forensicRecorder.start(sp, dim, wf);
		probe.setStructureScanning(true);
		optAcc.ifPresent(acc -> strataProbe.autoTickSample(mc, acc));
		String autoMsg = automatic.start(mc);
		WslCommandDisplay.notice(source::sendFeedback,
			"全自动跑图已开启 后台自动采集中",
			autoMsg + " 路过遗迹按 F9 点按钮或输入 /wsl 记 村庄 跑完按 F9 点完成导出");
		return 1;
	}

	private int runFieldPin(FabricClientCommandSource source, String label) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return 1;
		boolean sp = mc.hasSingleplayerServer();
		var optAcc = probe.mapAccess(mc);
		String dim = optAcc.map(WorldProbeController.MapAccess::dimension).orElse("unknown");
		String wf = optAcc.map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");

		if ("末地柱".equals(label.trim()) || "黑曜石柱".equals(label.trim()) || "pillars".equalsIgnoreCase(label.trim())) {
			String pMsg = optAcc.flatMap(acc -> strataProbe.scanEndPillarsIfLoaded(mc, acc))
				.map(h -> forensicRecorder.recordEndPillars(wf, sp, h))
				.orElse("请先靠近末地主岛加载全部 10 根黑曜石柱后再执行");
			WslCommandDisplay.notice(source::sendFeedback, "末地 10 黑曜石柱无盐采集", pMsg);
			return 1;
		}

		String topBiome = probe.topBiomes(1).stream().findFirst().map(Map.Entry::getKey).orElse("unknown");
		String res = forensicRecorder.recordFieldStructurePin(
			label, dim, wf, sp,
			mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ(),
			topBiome
		);
		WslCommandDisplay.notice(source::sendFeedback, "遗迹打点成功", res);
		return 1;
	}

	private int runSmartStrata(FabricClientCommandSource source) {
		Minecraft mc = Minecraft.getInstance();
		String msg = probe.mapAccess(mc)
			.map(acc -> strataProbe.smartSampleAroundPlayer(mc, acc))
			.orElse("请先进入世界后再执行采样");
		WslCommandDisplay.notice(source::sendFeedback, "智能多通道岩层同采", msg);
		return 1;
	}

	private void recordLiveCoverageSnapshot() {
		Minecraft mc = Minecraft.getInstance();
		boolean sp = mc.hasSingleplayerServer();
		String dim = probe.mapAccess(mc).map(WorldProbeController.MapAccess::dimension).orElse("unknown");
		String wf = probe.mapAccess(mc).map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");
		var cov = probe.coverageStats();
		String biomes = probe.topBiomes(12).stream().map(e -> e.getKey() + ":" + e.getValue()).reduce((a, b) -> a + "," + b).orElse("");
		forensicRecorder.recordCoverageSnapshot(dim, wf, sp, cov.uniqueAcceptedChunks(), cov.uniqueMacroRegions(),
			cov.acceptedQuartSamples(), cov.abandonedUnloadedChunks(), cov.diskBackpressureCount(),
			strataProbe.totalSamplesCount(), biomes);
	}

	private int runFieldFinish(FabricClientCommandSource source) {
		this.fieldRunActive = false;
		Minecraft mc = Minecraft.getInstance();
		boolean sp = mc.hasSingleplayerServer();
		String wf = probe.mapAccess(mc).map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");
		recordLiveCoverageSnapshot();

		int batches = 0;
		var allChans = strataProbe.allChannelSnapshots();
		for (var entry : allChans.entrySet()) {
			var ch = entry.getKey();
			batches += forensicRecorder.recordStrataSamples(
				ch.dimension(), wf, sp, ch.gradientId(), ch.anchorFullY(), ch.anchorZeroY(), entry.getValue()
			);
		}
		automatic.stop("跑图结束一键导出");
		String dumpMsg = forensicRecorder.exportAgentBundle();
		WslCommandDisplay.notice(source::sendFeedback,
			"跑图完成 多通道破译包已导出",
			"共封存 " + allChans.size() + " 条岩层通道 " + batches + " 批 遗迹 " + forensicRecorder.pinnedCount() + " 处 " + dumpMsg);
		return 1;
	}

	private int toggleWebBridge(FabricClientCommandSource source) {
		if (webBridge.url().isEmpty()) {
			webBridge.updateAccessSnapshot(probe.mapAccess(Minecraft.getInstance()));
			WslCommandDisplay.notice(source::sendFeedback, "本机实时副屏 已启动", webBridge.start(28765));
		} else {
			WslCommandDisplay.notice(source::sendFeedback, "本机实时副屏 已关闭", webBridge.stop());
		}
		return 1;
	}

	private int runNote(FabricClientCommandSource source, String memo) {
		Minecraft mc = Minecraft.getInstance();
		boolean sp = mc.hasSingleplayerServer();
		String dim = probe.mapAccess(mc).map(WorldProbeController.MapAccess::dimension).orElse("unknown");
		String wf = probe.mapAccess(mc).map(WorldProbeController.MapAccess::worldFingerprint).orElse("unknown");
		int cx = mc.player == null ? 0 : (mc.player.getBlockX() >> 4);
		int cz = mc.player == null ? 0 : (mc.player.getBlockZ() >> 4);
		WslCommandDisplay.notice(source::sendFeedback,
			"现场备注已记录", forensicRecorder.recordUserNote(memo, dim, wf, sp, cx, cz));
		return 1;
	}

	private int runServerDiagnostic(FabricClientCommandSource source) {
		Minecraft mc = Minecraft.getInstance();
		var optAcc = probe.mapAccess(mc);
		if (optAcc.isEmpty()) {
			WslCommandDisplay.notice(source::sendFeedback, "服务端核心与地形诊断", "尚未进入世界 请先进入服务器或存档");
			return 1;
		}
		var acc = optAcc.get();
		String serverBrand = (mc.player != null && mc.player.connection != null && mc.player.connection.serverBrand() != null)
			? mc.player.connection.serverBrand() : (mc.hasSingleplayerServer() ? "Integrated" : "Multiplayer");

		Map<String, Long> biomeMap = new LinkedHashMap<>();
		Set<String> seenIds = new LinkedHashSet<>();
		probe.topBiomes(16).forEach(e -> {
			biomeMap.put(e.getKey(), e.getValue());
			seenIds.add(e.getKey());
		});
		var packs = CustomDatapackPresetCatalog.detectInstalledDatapacks(seenIds);
		var presets = CustomDatapackPresetCatalog.loadAllPresetsWithLocalArchives(presetPacksDir);
		List<CustomWorldgenSeedCracker.StrataSample> strata = strataProbe.snapshot();
		int bTrue = 0;
		for (var s : strata) {
			if (s.isGradientBlock()) bTrue++;
		}
		var fp = ServerWorldgenIntelligenceEngine.fingerprintDimension(
			acc.dimension(), acc.minY(), acc.maxYExclusive(),
			biomeMap, List.of(acc.y()), bTrue, strata.size()
		);
		String packNames = packs.isEmpty() ? "原版命名空间或待跑图加载"
			: String.join(" ", packs.stream().map(CustomDatapackPresetCatalog.DatapackSignature::displayName).toList());
		forensicRecorder.recordIntelligenceFinding(
			"server_core_and_datapack_fingerprint", acc.dimension(), acc.worldFingerprint(), mc.hasSingleplayerServer(),
			Map.of(
				"server_brand", serverBrand,
				"family", fp.family().name(),
				"detected_packs", packNames,
				"indexed_presets", String.valueOf(presets.size()),
				"bedrock_status", fp.bedrockStatus().name(),
				"strata_channels", String.valueOf(strataProbe.allChannelSnapshots().size())
			)
		);
		String summary = "服务端核心 " + serverBrand
			+ " 地形包 " + packNames
			+ " 已采岩层 " + strataProbe.totalSamplesCount() + " 点 " + strataProbe.allChannelSnapshots().size() + " 通道 "
			+ fp.actionableStrategy();
		WslCommandDisplay.notice(source::sendFeedback, "全核心兼容与防线自检", summary);
		return 1;
	}
}
