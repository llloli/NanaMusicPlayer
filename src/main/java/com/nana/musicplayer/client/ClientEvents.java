package com.nana.musicplayer.client;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.music.Prefetcher;
import com.nana.musicplayer.client.ui.LayoutBoundsGate;
import com.nana.musicplayer.client.ui.PlayerScreen;
import com.nana.musicplayer.client.ui.PlayerWindow;
import com.nana.musicplayer.client.weather.PrecipitationType;
import com.nana.musicplayer.client.weather.WeatherDebug;
import com.nana.musicplayer.client.weather.WeatherReading;
import com.nana.musicplayer.client.weather.render.VolumetricCloudRenderer;
import com.nana.musicplayer.client.weather.render.WaterFilmRenderer;
import com.mojang.brigadier.CommandDispatcher;
import io.github.ssbaxys.lumina.widget.TextField;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.lwjgl.glfw.GLFW;

/**
 * 客户端事件钩子：按键注册、Lumina 播放器窗口开关、按键捕获、
 * 客户端指令、HUD 渲染以及离开世界时的清理。
 */
public final class ClientEvents {

    private ClientEvents() {
    }

    @EventBusSubscriber(modid = NanaMusicPlayer.MODID, value = Dist.CLIENT)
    public static final class ModBus {
        private ModBus() {
        }

        @SubscribeEvent
        public static void onClientSetup(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent event) {
            DebugLog.init();
            com.nana.musicplayer.music.HttpMusicSource.setOnAuthExpired(() ->
                    net.minecraft.client.Minecraft.getInstance().execute(() -> {
                        com.nana.musicplayer.client.ui.PlayerWindow.logoutBecauseExpired();
                    }));
            com.nana.musicplayer.network.Network.setClientHooks(
                    com.nana.musicplayer.client.ui.MusicRoomPanel.hooks());
            // 屏幕右上角的 Lumina HUD Toast 使用浅色主题，与播放器界面保持一致。
            event.enqueueWork(() -> io.github.ssbaxys.lumina.hud.Hud.get()
                    .setTheme(io.github.ssbaxys.lumina.style.Theme.light()));
            // 播放失败消息在客户端启动后就绑定，不依赖玩家窗口是否打开。
            event.enqueueWork(PlayerWindow::bindFailureNotifications);
            // 字体目录在启动时创建，而不是等到第一次打开设置页才创建。
            event.enqueueWork(() -> com.nana.musicplayer.client.font.FontService.fontsDirectory());
            // 体积云的 64³ 噪声体积在后台生成，避免第一次打开播放器时卡住渲染线程。
            VolumetricCloudRenderer.prepareNoise();
        }

        @SubscribeEvent
        public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
            event.register(KeyBindings.OPEN_LUMINA);
        }

        @SubscribeEvent
        public static void onRegisterShaders(RegisterShadersEvent event) {
            VolumetricCloudRenderer.registerShader(event);
            WaterFilmRenderer.registerShader(event);
        }
    }

    @EventBusSubscriber(modid = NanaMusicPlayer.MODID, value = Dist.CLIENT)
    public static final class GameBus {
        /** 每个服务器连接只登记一次「已装模组」；离开世界时重置。 */
        private static boolean presenceSent;

        private GameBus() {
        }

        @SubscribeEvent
        public static void onClientTick(ClientTickEvent.Post event) {
            var minecraft = Minecraft.getInstance();
            while (KeyBindings.OPEN_LUMINA.consumeClick()) {
                if (minecraft.screen == null) {
                    PlayerWindow.requestOpenPlayerScreen();
                }
            }
            // 加入服务器后的第一帧登记「已装模组」；即使从不打开播放器，服务端也能在分享列表里看到。
            if (minecraft.player != null && !presenceSent) {
                presenceSent = true;
                com.nana.musicplayer.client.ui.MusicRoomPanel.reportPresence();
            }
            // 正在播放队列接近末尾时，按需继续拉取远程歌单 / 歌手列表的下一页。
            if (minecraft.player != null) {
                com.nana.musicplayer.music.MusicLibrary.get().controller()
                        .maybePrefetchQueue();
            }
            // 字体配置与播放器窗口无关：进入世界后即加载，保证歌词 HUD 也使用持久化字体。
            if (minecraft.player != null || minecraft.screen instanceof PlayerScreen) {
                PlayerWindow.tickFonts();
            }
            // 当前歌曲接近结束时预加载下一首；不依赖播放器窗口或世界是否打开。
            Prefetcher.tick();
            // 定期校验登录凭证；过期时尝试续期，续期失败才真正退出登录。
            PlayerWindow.verifyStoredLogin();
            // 积雪不随主界面关闭而清零；雪停后的融雪在客户端 tick 里持续推进。
            com.nana.musicplayer.client.weather.SnowCover.get().tick();
        }

        /** 打开快捷键也可以关闭 Lumina 窗口（弹窗打开时仍由 Esc 处理）。 */
        @SubscribeEvent
        public static void onScreenKeyPressed(ScreenEvent.KeyPressed.Pre event) {
            if (!(event.getScreen() instanceof PlayerScreen screen)) {
                return;
            }
            // 输入框正在输入时，字母键属于文本输入，不能触发打开/关闭界面等全局快捷键。
            boolean typing = screen.ui().focused() instanceof TextField;
            if (!KeyBindings.capturing
                    && !typing
                    && KeyBindings.OPEN_LUMINA.matches(event.getKeyCode(), event.getScanCode())) {
                event.setCanceled(true);
                if (!Boolean.TRUE.equals(PlayerWindow.fontLoading().peek())
                        && !PlayerWindow.hasPopupOpen()) {
                    screen.onClose();
                }
                while (KeyBindings.OPEN_LUMINA.consumeClick()) {
                }
                return;
            }
            // 总开关关闭时 U 不再触发 Lumina 的布局边界显示；输入框聚焦时仍正常输入字母 U。
            if (!LayoutBoundsGate.enabled()
                    && event.getKeyCode() == GLFW.GLFW_KEY_U
                    && !KeyBindings.capturing
                    && !typing) {
                event.setCanceled(true);
            }
        }

        /** 客户端指令：总开关开启后 U 才能切换布局边界显示。 */
        @SubscribeEvent
        public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
            registerLayoutCommand(event.getDispatcher(), "nanamusicplayer");
            registerLayoutCommand(event.getDispatcher(), "nmp");
            registerWeatherCommand(event.getDispatcher(), "nanamusicplayer");
            registerWeatherCommand(event.getDispatcher(), "nmp");
        }

        private static void registerWeatherCommand(CommandDispatcher<CommandSourceStack> dispatcher,
                                                    String root) {
            dispatcher.register(Commands.literal(root)
                    .then(Commands.literal("weather")
                            .executes(context -> {
                                WeatherReading forced = WeatherDebug.forced();
                                String message = forced == null
                                        ? "天气特效调试：自动跟随当前世界"
                                        : "天气特效调试：手动预览 " + WeatherDebug.label();
                                context.getSource().sendSuccess(() -> Component.literal(message), false);
                                return 1;
                            })
                            .then(Commands.literal("auto").executes(context -> {
                                WeatherDebug.clear();
                                context.getSource().sendSuccess(() -> Component.literal(
                                        "天气特效调试：已恢复自动跟随"), false);
                                return 1;
                            }))
                            .then(force("clear", "晴天",
                                    new WeatherReading(true, false, false, PrecipitationType.NONE)))
                            .then(force("cloudy", "阴天",
                                    new WeatherReading(true, true, false, PrecipitationType.NONE)))
                            .then(force("rain", "下雨",
                                    new WeatherReading(true, true, false, PrecipitationType.RAIN)))
                            .then(force("snow", "下雪",
                                    new WeatherReading(true, true, false, PrecipitationType.SNOW)))
                            .then(force("thunder", "只打雷",
                                    new WeatherReading(true, true, true, PrecipitationType.NONE)))
                            .then(force("rain_thunder", "下雨并打雷",
                                    new WeatherReading(true, true, true, PrecipitationType.RAIN)))
                            .then(force("snow_thunder", "下雪并打雷",
                                    new WeatherReading(true, true, true, PrecipitationType.SNOW)))));
        }

        private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> force(
                String name, String label, WeatherReading reading) {
            return Commands.literal(name).executes(context -> {
                WeatherDebug.force(label, reading);
                context.getSource().sendSuccess(() -> Component.literal(
                        "天气特效调试：手动预览 " + label), false);
                return 1;
            });
        }

        private static void registerLayoutCommand(CommandDispatcher<CommandSourceStack> dispatcher,
                                                  String root) {
            dispatcher.register(Commands.literal(root)
                    .then(Commands.literal("layout")
                            .then(Commands.literal("on").executes(context -> {
                                LayoutBoundsGate.setEnabled(true);
                                context.getSource().sendSuccess(() -> Component.literal(
                                        "布局显示总开关已开启；按 U 切换布局边界显示"), false);
                                return 1;
                            }))
                            .then(Commands.literal("off").executes(context -> {
                                LayoutBoundsGate.setEnabled(false);
                                context.getSource().sendSuccess(() -> Component.literal(
                                        "布局显示总开关已关闭；按 U 不再切换"), false);
                                return 1;
                            }))
                            .executes(context -> {
                                boolean on = LayoutBoundsGate.enabled();
                                context.getSource().sendSuccess(() -> Component.literal(
                                        "布局显示总开关当前：" + (on ? "开启" : "关闭")), false);
                                return on ? 1 : 0;
                            })));
        }

        /** 每帧执行：缓存维护、歌词 HUD 渲染以及按键捕获的兜底轮询。 */
        @SubscribeEvent
        public static void onRenderGui(RenderGuiEvent.Post event) {
            com.nana.musicplayer.music.CacheManager.tick();
            com.nana.musicplayer.client.lyric.LyricHud.render(event.getGuiGraphics());
            if (KeyBindings.capturing
                    && KeyBindings.captureTarget() == KeyBindings.CaptureTarget.OPEN_LUMINA) {
                var window = Minecraft.getInstance().getWindow();
                for (int key = 32; key < 349; key++) {
                    if (key == GLFW.GLFW_KEY_ESCAPE) {
                        continue;   // 由 ScreenEvent.KeyPressed.Pre 处理
                    }
                    if (com.mojang.blaze3d.platform.InputConstants
                            .isKeyDown(window.getWindow(), key)) {
                        if (KeyBindings.isCurrentKey(key)) {
                            // 与上次相同的按键：视为取消，保留原绑定。
                            KeyBindings.cancelCapture();
                        } else {
                            KeyBindings.applyCapturedKey(
                                    com.mojang.blaze3d.platform.InputConstants.getKey(key, 0));
                        }
                        PlayerWindow.onKeyCaptured();
                        break;
                    }
                }
            }
        }

        /**
         * 按键重绑等待期间，所有按键事件都会被截获。
         *
         * <p>打开界面快捷键仍按原逻辑捕获单个按键；上一曲 / 下一曲必须捕获
         * 「修饰键 + 最终按键」，仅按修饰键或没有修饰键的普通键不会提交绑定。</p>
         */
        @SubscribeEvent
        public static void onKeyPressed(ScreenEvent.KeyPressed.Pre event) {
            if (!(event.getScreen() instanceof PlayerScreen) || !KeyBindings.capturing) {
                return;
            }
            int key = event.getKeyCode();
            KeyBindings.CaptureTarget target = KeyBindings.captureTarget();
            if (target == KeyBindings.CaptureTarget.OPEN_LUMINA) {
                if (key == GLFW.GLFW_KEY_ESCAPE || KeyBindings.isCurrentKey(key)) {
                    KeyBindings.cancelCapture();
                } else {
                    KeyBindings.applyCapturedKey(com.mojang.blaze3d.platform.InputConstants
                            .getKey(key, event.getScanCode()));
                }
                PlayerWindow.onKeyCaptured();
                event.setCanceled(true);
                return;
            }
            if (target == KeyBindings.CaptureTarget.PREVIOUS_SONG
                    || target == KeyBindings.CaptureTarget.NEXT_SONG) {
                if (key == GLFW.GLFW_KEY_ESCAPE) {
                    KeyBindings.cancelCapture();
                    PlayerWindow.onKeyCaptured();
                } else if (KeyBindings.isModifierKey(key)) {
                    // 只按下修饰键时继续等待最终按键；Shift 本身不允许作为修饰键，给出提示。
                    if (KeyBindings.isDisallowedModifierKey(key)) {
                        PlayerWindow.onComboCaptureRejected();
                    }
                } else if (KeyBindings.applyCapturedCombo(event.getModifiers(), key)) {
                    PlayerWindow.onKeyCaptured();
                } else {
                    PlayerWindow.onComboCaptureRejected();
                }
                event.setCanceled(true);
                return;
            }
            KeyBindings.cancelCapture();
            PlayerWindow.onKeyCaptured();
            event.setCanceled(true);
        }

        /**
         * 全局播放控制快捷键：上一曲 / 下一曲。
         *
         * <p>使用原始键盘事件而不是 KeyMapping，因为需要支持修饰键组合。
         * 仅在游戏内无界面或播放器主界面没有文本输入框聚焦时触发，避免输入文字时误切歌。</p>
         */
        @SubscribeEvent
        public static void onInputKey(InputEvent.Key event) {
            if (event.getAction() != GLFW.GLFW_PRESS || KeyBindings.capturing) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (!playbackShortcutAllowed(minecraft)) {
                return;
            }
            if (KeyBindings.matchesPrevSong(event.getKey(), event.getModifiers())) {
                PlayerWindow.previousSong();
            } else if (KeyBindings.matchesNextSong(event.getKey(), event.getModifiers())) {
                PlayerWindow.nextSong();
            }
        }

        /** 快捷键只在游戏内（无界面）或播放器主界面未输入时生效。 */
        private static boolean playbackShortcutAllowed(Minecraft minecraft) {
            if (minecraft.screen == null) {
                return minecraft.player != null;
            }
            if (minecraft.screen instanceof PlayerScreen screen) {
                return !(screen.ui().focused() instanceof TextField);
            }
            // 其他界面可能是聊天、告示牌、书页或带输入框的容器；一律不触发播放快捷键。
            return false;
        }

        /**
         * 离开世界时停止播放并丢弃临时内存状态
         * （会话缓存、房间状态、界面记忆等）。磁盘缓存会保留。
         */
        @SubscribeEvent
        public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
            presenceSent = false;
            com.nana.musicplayer.music.MusicLibrary library =
                    com.nana.musicplayer.music.MusicLibrary.get();
            library.cancelPendingPlayback();
            library.player().stop();
            library.clearCaches();
            com.nana.musicplayer.client.ui.MusicRoomPanel.onDisconnect();
            com.nana.musicplayer.client.ui.UiMemory.clear();
            PlayerWindow.shutdownWeather();
            PlayerWindow.resetFontsOnWorldExit();
            com.nana.musicplayer.client.weather.SnowCover.get().clear();
            PlayerWindow.resetListTabMemory();
        }
    }
}
