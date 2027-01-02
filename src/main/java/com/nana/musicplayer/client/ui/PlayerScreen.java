package com.nana.musicplayer.client.ui;

import com.nana.musicplayer.client.KeyBindings;
import com.nana.musicplayer.client.lyric.LyricHud;
import io.github.ssbaxys.lumina.anim.Easing;
import io.github.ssbaxys.lumina.layout.Align;
import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.layout.StackLayout;
import io.github.ssbaxys.lumina.markup.Bindings;
import io.github.ssbaxys.lumina.markup.CssProperties;
import io.github.ssbaxys.lumina.markup.MarkupView;
import io.github.ssbaxys.lumina.neoforge.LuminaScreen;
import io.github.ssbaxys.lumina.node.UiRoot;
import io.github.ssbaxys.lumina.render.Color;
import io.github.ssbaxys.lumina.style.ModernTheme;
import io.github.ssbaxys.lumina.style.Styles;
import io.github.ssbaxys.lumina.style.ThemeVar;
import io.github.ssbaxys.lumina.widget.Panel;
import io.github.ssbaxys.lumina.widget.TextField;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * 基于 Lumina UI 的主窗口：布局与样式位于
 * {@code assets/nanamusicplayer/ui/player_main.html} 和 {@code player_main.css}。
 *
 * <p>窗口沿用历史设计尺寸，由 {@link UiMetrics} 把 780x470 设计像素按当前屏幕与缩放设置换算，
 * 使窗口尺寸与缩放后的内容保持一致。</p>
 */
public final class PlayerScreen extends LuminaScreen {
    /** 关闭动画播放期间为 true，避免重复按 Esc 或点击关闭时叠加动画。 */
    private boolean closing;
    /** 替身焦点目标，让 IME 修复类模组认为有活动的文本输入框。 */
    private net.minecraft.client.gui.components.EditBox imeProxy;
    private int imeLogX = -1;
    private int imeLogY = -1;
    private int imeLogW = -1;
    private int imeLogH = -1;
    /** 空格键按住标志，避免键盘重复事件反复切换播放状态。 */
    private boolean spaceHeld;
    private static final String MARKUP = "nanamusicplayer:ui/player_main.html";
    /** 强调色 30% 透明度的软底，用于当前播放行/选中歌单等背景。 */
    private static final ThemeVar<Integer> ACCENT_SOFT =
            ThemeVar.of("nana-accent-soft", Integer.class, 0x4D9F9F9F);

    static {
        CssProperties.token("--nana-accent-soft", ACCENT_SOFT);
    }

    public PlayerScreen() {
        super(Component.translatable("screen.nanamusicplayer.lumina_player"), PlayerScreen::build);
    }

    @Override
    protected void init() {
        super.init();
        spaceHeld = false;
        if (imeProxy == null) {
            imeProxy = new net.minecraft.client.gui.components.EditBox(
                    Minecraft.getInstance().font, 0, 0, 1, 1, Component.empty());
            imeProxy.setBordered(false);
            imeProxy.setAlpha(0f);
            imeProxy.setResponder(text -> PlayerWindow.searchQuery().set(text));
        }
        // 加入控件列表：IME 修复类模组会查找处于聚焦状态的 EditBox。
        addRenderableWidget(imeProxy);
    }

    private static UiRoot build(LuminaScreen screen) {
        var window = Minecraft.getInstance().getWindow();
        UiMetrics metrics = UiMetrics.forScreen(window.getGuiScaledWidth(), window.getGuiScaledHeight(),
                com.nana.musicplayer.config.MusicPlayerConfig.followGameguiZoom(),
                com.nana.musicplayer.config.MusicPlayerConfig.customZoomScale());

        // 布局和样式来自模组内置资源。
        FitLabel.register();
        PlayerWindow.bindCallbacks();
        UiFiles.ensureExtracted();
        // 图标以 Lumina 动态纹理上传（GL_LINEAR），不再依赖逐个 .mcmeta。
        IconTextures.ensureLoaded();
        MarkupView view = MarkupView.resource(MARKUP, new Bindings()
                        .handler("close", screen::onClose)
                        .signal("position", PlayerWindow.position())
                        .signal("volumeOpen", PlayerWindow.volumeOpen())
                        .signal("volume", PlayerWindow.volume())
                        .handler("volume-changed", PlayerWindow::onVolumeChanged)
                        .handler("close-volume", PlayerWindow::closeVolumePopup)
                        .signal("queueOpen", PlayerWindow.queueOpen())
                        .handler("toggle-queue", PlayerWindow::toggleQueue)
                        .handler("close-queue", PlayerWindow::closeQueue)
                        .signal("messageOpen", PlayerWindow.messageOpen())
                        .signal("messageNew", PlayerWindow.messageNew())
                        .handler("toggle-messages", PlayerWindow::toggleMessages)
                        .handler("close-messages", PlayerWindow::closeMessages)
                        .handler("clear-messages", PlayerWindow::clearMessages)
                        .signal("profileOpen", PlayerWindow.profileOpen())
                        .handler("open-profile", PlayerWindow::openProfile)
                        .handler("close-profile", PlayerWindow::closeProfile)
                        .signal("loginVisible", PlayerWindow.loginVisible())
                        .signal("qrOpen", PlayerWindow.qrOpen())
                        .signal("cookieOpen", PlayerWindow.cookieOpen())
                        .signal("cookieText", PlayerWindow.cookieText())
                        .signal("vip", PlayerWindow.vip())
                        .signal("songPreload", PlayerWindow.songPreload())
                        .signal("millionPlaylistEnabled", PlayerWindow.millionPlaylistEnabled())
                        .signal("daily30PlaylistEnabled", PlayerWindow.daily30PlaylistEnabled())
                        .signal("mainPage", PlayerWindow.mainPage())
                        .signal("roomsLobbyOpen", MusicRoomPanel.lobbyOpen())
                        .signal("roomOpen", MusicRoomPanel.roomOpen())
                        .handler("back-to-lobby", MusicRoomPanel::backToLobby)
                        .signal("roomSettingsOpen", MusicRoomPanel.roomSettingsOpen())
                        .handler("open-room-settings", MusicRoomPanel::openRoomSettings)
                        .handler("close-room-settings", MusicRoomPanel::closeRoomSettings)
                        .handler("open-rename-room", MusicRoomPanel::openRenameRoom)
                        .signal("roomDeleteOpen", MusicRoomPanel.deleteOpen())
                        .handler("ask-delete-room", MusicRoomPanel::askDelete)
                        .handler("cancel-delete-room", MusicRoomPanel::cancelDelete)
                        .handler("confirm-delete-room", MusicRoomPanel::confirmDelete)
                        .signal("permOpen", MusicRoomPanel.permOpen())
                        .signal("permAddSongs", MusicRoomPanel.permAddSongs())
                        .signal("permPlayPause", MusicRoomPanel.permPlayPause())
                        .signal("permPrevNext", MusicRoomPanel.permPrevNext())
                        .signal("permSeek", MusicRoomPanel.permSeek())
                        .signal("roomApproveSongAdds", MusicRoomPanel.roomApproveSongAdds())
                        .handler("room-approve-adds-changed",
                                MusicRoomPanel::onRoomApproveSongAddsChanged)
                        .handler("cancel-permission", MusicRoomPanel::cancelPermission)
                        .handler("confirm-permission", MusicRoomPanel::confirmPermission)
                        .signal("inviteOpen", MusicRoomPanel.inviteOpen())
                        .signal("inviteQuery", MusicRoomPanel.inviteQuery())
                        .handler("open-invite", MusicRoomPanel::openInvite)
                        .handler("close-invite", MusicRoomPanel::closeInvite)
                        .handler("confirm-invite", MusicRoomPanel::confirmInvite)
                        .signal("canJoinRoom", MusicRoomPanel.canJoinRoom())
                        .signal("inRoom", MusicRoomPanel.inRoom())
                        .handler("join-room", MusicRoomPanel::joinRoom)
                        .signal("roomLeaveOpen", MusicRoomPanel.leaveOpen())
                        .handler("ask-leave-room", MusicRoomPanel::askLeave)
                        .handler("cancel-leave-room", MusicRoomPanel::cancelLeave)
                        .handler("confirm-leave-room", MusicRoomPanel::confirmLeave)
                        .handler("toggle-room-songs", MusicRoomPanel::toggleRoomSongs)
                        .handler("add-song-to-room", PlayerWindow::addCurrentSongToRoom)
                        .handler("remove-song-from-room", PlayerWindow::removeCurrentSongFromRoom)
                        .handler("show-main", PlayerWindow::showMain)
                        .handler("show-rooms", MusicRoomPanel::show)
                        .handler("create-room", MusicRoomPanel::createRoom)
                        .signal("roomsCreateOpen", MusicRoomPanel.createOpen())
                        .signal("roomName", MusicRoomPanel.roomName())
                        .handler("cancel-create-room", MusicRoomPanel::cancelCreate)
                        .handler("confirm-create-room", MusicRoomPanel::confirmCreate)
                        .signal("songMenuOpen", PlayerWindow.songMenuOpen())
                        .signal("shareMenuOpen", PlayerWindow.shareMenuOpen())
                        .signal("shareCardOpen", PlayerWindow.shareCardOpen())
                        .signal("shareQuery", PlayerWindow.shareQuery())
                        .handler("open-share-menu", PlayerWindow::openShareMenuFromClick)
                        .handler("add-song-to-queue", PlayerWindow::addCurrentSongToQueue)
                        .handler("share-to-player", PlayerWindow::openShareCard)
                        .handler("share-to-server", PlayerWindow::shareSongToServer)
                        .handler("close-share-card", PlayerWindow::closeShareCard)
                        .handler("confirm-share", PlayerWindow::confirmShare)
                        .signal("addToPlaylistOpen", PlayerWindow.addToPlaylistOpen())
                        .handler("open-add-to-playlist", PlayerWindow::openAddToPlaylist)
                        .handler("remove-from-playlist", PlayerWindow::removeFromPlaylist)
                        .handler("close-add-to-playlist", PlayerWindow::closeAddToPlaylist)
                        .handler("close-song-menu", PlayerWindow::closeSongMenu)
                        .signal("followGameguiZoom", PlayerWindow.followGameZoom())
                        .signal("customZoomScale", PlayerWindow.customZoomScale())
                        .handler("apply-zoom", PlayerWindow::applyCustomZoom)
                        .signal("appTitle", PlayerWindow.appTitle())
                        .handler("apply-app-title", PlayerWindow::applyAppTitle)
                        .signal("toastVisible", PlayerWindow.toastVisible())
                        .signal("searchMode", SearchPanel.searchMode())
                        .signal("searchInDetail", SearchPanel.searchInDetail())
                        .signal("searchTab", SearchPanel.searchTab())
                        .signal("searchSortVisible", SearchPanel.searchSortVisible())
                        .signal("searchQuery", PlayerWindow.searchQuery())
                        .handler("open-search", SearchPanel::open)
                        .handler("do-search", SearchPanel::doSearch)
                        .handler("search-back", SearchPanel::backToSearchResults)
                        .handler("search-sort-toggle", SearchPanel::toggleSortOrder)
                        .action("search-tab", (argument, source) ->
                                SearchPanel.selectTab(Integer.parseInt(argument.trim())))
                        .handler("open-qr", PlayerWindow::openQrLogin)
                        .handler("open-cookie", PlayerWindow::openCookieLogin)
                        .handler("submit-cookie", PlayerWindow::submitCookieLogin)
                        .handler("cycle-quality", PlayerWindow::cycleQuality)
                        .handler("toggle-lyrics", PlayerWindow::toggleLyrics)
                        .handler("move-lyric", PlayerWindow::moveLyrics)
                        .signal("menuOpen", PlayerWindow.menuOpen())
                        .signal("aboutOpen", PlayerWindow.aboutOpen())
                        .signal("loggedIn", PlayerWindow.loggedInSignal())
                        .handler("toggle-menu", PlayerWindow::toggleMenu)
                        .handler("close-menu", PlayerWindow::closeMenu)
                        .handler("open-about", PlayerWindow::openAbout)
                        .handler("close-about", PlayerWindow::closeAbout)
                        .signal("discoverTab", PlayerWindow.discoverTab())
                        .signal("playlistsTab", PlayerWindow.playlistsTab())
                        .handler("show-discover", PlayerWindow::showDiscover)
                        .handler("refresh-discover", PlayerWindow::refreshDiscover)
                        .handler("show-playlists", PlayerWindow::showPlaylists)
                        .signal("settingsOpen", PlayerWindow.settingsOpen())
                        .handler("open-settings", PlayerWindow::openSettings)
                        .handler("close-settings", PlayerWindow::closeSettings)
                        .signal("settingsCache", PlayerWindow.settingsCache())
                        .signal("settingsLyric", PlayerWindow.settingsLyric())
                        .signal("settingsAppearance", PlayerWindow.settingsAppearance())
                        .signal("settingsPlaylist", PlayerWindow.settingsPlaylist())
                        .signal("backgroundBlur", PlayerWindow.backgroundBlur())
                        .signal("accentPickerOpen", PlayerWindow.accentPickerOpen())
                        .signal("accentPickerColor", PlayerWindow.accentPickerColor())
                        .handler("open-accent-picker", PlayerWindow::openAccentPicker)
                        .handler("close-accent-picker", PlayerWindow::closeAccentPicker)
                        .handler("confirm-accent-picker", PlayerWindow::confirmAccentPicker)
                        .action("select-accent", (argument, source) ->
                                PlayerWindow.selectAccentPreset(argument.trim()))
                        .signal("weatherEffectsEnabled", PlayerWindow.weatherEffectsEnabled())
                        .handler("pick-background", BackgroundManager::pickBackground)
                        .handler("clear-background", BackgroundManager::clearBackground)
                        .signal("lyricFollowCover", PlayerWindow.lyricFollowCover())
                        .signal("lyricGradient", PlayerWindow.lyricGradient())
                        .signal("lyricGradientWidth", PlayerWindow.lyricGradientWidth())
                        .signal("lyricGradientWidth2", PlayerWindow.lyricGradientWidth2())
                        .signal("lyricPreset", PlayerWindow.lyricPreset())
                        .signal("lyricAlignment", PlayerWindow.lyricAlignment())
                        .signal("lyricColorHex", PlayerWindow.lyricColorHex())
                        .signal("lyricFontScale", PlayerWindow.lyricFontScale())
                        .signal("lyricTranslationScale", PlayerWindow.lyricTranslationScale())
                        .signal("lyricTranslationAlpha", PlayerWindow.lyricTranslationAlpha())
                        .signal("lyricGlowRadius", PlayerWindow.lyricGlowRadius())
                        .signal("lyricGlowStrength", PlayerWindow.lyricGlowStrength())
                        .signal("lyricOutlineWidth", PlayerWindow.lyricOutlineWidth())
                        .signal("lyricOutlineOpacity", PlayerWindow.lyricOutlineOpacity())
                        .signal("lyricInnerGlowWidth", PlayerWindow.lyricInnerGlowWidth())
                        .signal("lyricInnerGlowOpacity", PlayerWindow.lyricInnerGlowOpacity())
                        .signal("lyricUnsungAlpha", PlayerWindow.lyricUnsungAlpha())
                        .signal("lyricContextAlpha", PlayerWindow.lyricContextAlpha())
                        .signal("lyricLines", PlayerWindow.lyricLines())
                        .signal("lyricLineGap", PlayerWindow.lyricLineGap())
                        .signal("lyricMaxChars", PlayerWindow.lyricMaxChars())
                        .signal("settingsKeys", PlayerWindow.settingsKeys())
                        .signal("settingsLog", PlayerWindow.settingsLog())
                        .signal("debugLog", PlayerWindow.debugLog())
                        .signal("settingsPlaceholder", PlayerWindow.settingsPlaceholder())
                        .signal("caxtonAvailable", PlayerWindow.caxtonAvailable())
                        .signal("fontLoading", PlayerWindow.fontLoading())
                        .signal("cacheLimit", PlayerWindow.cacheLimit())
                        .handler("cache-limit-changed", CacheSettings::onCacheLimitChanged)
                        .signal("cacheClearSongs", PlayerWindow.cacheClearSongs())
                        .signal("cacheClearCovers", PlayerWindow.cacheClearCovers())
                        .signal("cacheClearLyrics", PlayerWindow.cacheClearLyrics())
                        .handler("clear-cache", CacheSettings::clear)
                        .handler("jump-to-playing", PlayerWindow::jumpToPlaying)
                        .handler("capture-key", PlayerWindow::startKeyCapture)
                        .handler("capture-prev-key", PlayerWindow::startPreviousSongKeyCapture)
                        .handler("capture-next-key", PlayerWindow::startNextSongKeyCapture)
                        .handler("refresh-log", PlayerWindow::refreshPlayLog)
                        .handler("clear-log", PlayerWindow::clearPlayLog)
                        .action("settings-tab", (argument, source) ->
                                PlayerWindow.selectSettingsTab(Integer.parseInt(argument.trim())))
                        .handler("logout", PlayerWindow::logoutAndRefresh)
                        .signal("logoutConfirmOpen", PlayerWindow.logoutConfirmOpen())
                        .handler("request-logout", PlayerWindow::requestLogout)
                        .handler("cancel-logout", PlayerWindow::cancelLogout)
                        .handler("confirm-logout", PlayerWindow::confirmLogout)
                        .handler("seek", PlayerWindow::onSeek)
                        .handler("toggle-play", PlayerWindow::togglePlay)
                        .handler("prev-song", PlayerWindow::previousSong)
                        .handler("next-song", PlayerWindow::nextSong)
                        .handler("cycle-mode", PlayerWindow::cycleMode)
                        .handler("toggle-volume", PlayerWindow::toggleVolumePopup))
                .resources(UiFiles::read)
                        .onBuild(PlayerWindow::attach);
        // 窗口自身的边界固定到整数 GUI 像素，且与屏幕同奇偶，保证居中偏移也是整数。
        // 天气层现在由着色器 SDF 圆角遮罩裁切，不再需要把宿主向内缩；但整数窗口仍能让宿主
        // scissor、背景 SDF 纹理和天气边缘落在稳定的像素网格上，避免半像素导致的直边锯齿/细缝。
        int screenWidth = metrics.screenWidth();
        int screenHeight = metrics.screenHeight();
        int windowWidth = Math.max(1, Math.min(screenWidth, Math.round(metrics.windowWidth())));
        int windowHeight = Math.max(1, Math.min(screenHeight, Math.round(metrics.windowHeight())));
        if (((screenWidth - windowWidth) & 1) != 0) {
            windowWidth += windowWidth < screenWidth ? 1 : -1;
        }
        if (((screenHeight - windowHeight) & 1) != 0) {
            windowHeight += windowHeight < screenHeight ? 1 : -1;
        }
        view.width(Dim.px(windowWidth)).height(Dim.px(windowHeight));

        // 不添加全屏暗化层：窗口外壳本身半透明，背后的世界应保持可读。
        // 宽度/高度同奇偶后，StackLayout 居中得到的窗口左上角自然是整数像素。
        Panel root = Panel.box(new StackLayout(Align.CENTER, Align.CENTER))
                .fill()
                .add(view);

        int accent = 0xFF000000
                | com.nana.musicplayer.config.MusicPlayerConfig.uiAccentColor();
        UiRoot uiRoot = new UiRoot(root, ModernTheme.light(accent)
                .set(ACCENT_SOFT, Color.withAlpha(accent, 0x4D)));
        // 统一的提示框外观：磨砂玻璃加折射边缘。
        HoverTip.applyStyle(uiRoot);
        return uiRoot;
    }

    /**
     * 跳过原版界面遮罩（变暗与模糊）。{@link LuminaScreen#render} 绘制界面前会调用
     * {@code renderBackground}，这正是覆盖世界画面的暗色层来源；保持空实现即可让窗口后方的
     * 世界保持清晰。
     */
    @Override
    public void renderBackground(net.minecraft.client.gui.GuiGraphics graphics,
                                 int mouseX, int mouseY, float partialTick) {
        // 有意留空
    }

    /**
     * 界面打开时 HUD 渲染事件不会触发，因此进度条、播放控制图标、正在播放文本以及其它每帧更新
     * （由 PlayerWindow.tickPlayer 驱动）改由界面自己的渲染流程驱动。
     */
    @Override
    public void render(net.minecraft.client.gui.GuiGraphics graphics, int mouseX, int mouseY,
                       float partialTick) {
        // 总开关关闭时任何路径都不能留下布局边界覆盖层。
        if (!LayoutBoundsGate.enabled()) {
            ui().layoutBounds(false);
        }
        syncImeFocus();
        // 先完成布局再扫描天气容器：首帧容器的宽高可能还没有量出来，否则顶部积雪要等到
        // 下一个 0.25 秒扫描周期，看起来像等打开动画结束后才加载。
        ui().layoutIfNeeded();
        // 天气系统在 UI 绘制前推进，保证这一帧画到的是最新通道与粒子状态。
        WeatherManager.tick();
        super.render(graphics, mouseX, mouseY, partialTick);

        // 歌词摆放编辑器打开时，把真实歌词块绘制在它上层。
        if (LyricEditor.isOpen()) {
            LyricHud.render(graphics, true);
        }
        PlayerWindow.tickProgress();
        PlayerWindow.tickPlayer();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (Boolean.TRUE.equals(PlayerWindow.fontLoading().peek())) {
            return true;
        }
        // 右键命中歌曲行：在该行点击位置右下角打开行菜单，先定位再显示。
        if (button == 1 && PlayerWindow.openSongMenuAtRow((float) mouseX, (float) mouseY)) {
            return true;
        }
        // 进度条拖动开始必须在 UI 处理（会触发 onSeek）之前记下。
        PlayerWindow.onMousePressed((float) mouseX, (float) mouseY);
        boolean handled = super.mouseClicked(mouseX, mouseY, button);
        // 在同一次点击事件里同步代理框位置，否则首次弹出的 IME 候选窗会使用过期的 (0,0) 坐标。
        // 第一次点击时 UI 焦点可能尚未上报，因此退回到搜索输入框本身。
        var field = ui().focused();
        if (!(field instanceof io.github.ssbaxys.lumina.widget.TextField)) {
            field = ui().content() == null ? null : ui().content().findById("search-input");
        }
        if (field != null && imeProxy != null) {
            imeProxy.setX((int) Math.round(field.screenX()) + 10);
            imeProxy.setY((int) Math.round(field.screenY()) + 4);
            imeProxy.setWidth(Math.max(1, (int) Math.round(field.width())));
            imeProxy.setHeight(Math.max(14, (int) Math.round(field.height())));
        }
        syncImeFocus();
        return handled;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (Boolean.TRUE.equals(PlayerWindow.fontLoading().peek())) {
            return true;
        }
        boolean handled = super.mouseReleased(mouseX, mouseY, button);
        // 松开进度条时才真正跳转（拖动期间只跟随滑块）。
        PlayerWindow.onSeekReleased();
        return handled;
    }

    /**
     * 让 {@link #getFocused()} 与 Lumina UI 保持同步：当它的某个文本输入框聚焦时，
     * 界面会暴露一个 {@code EditBox} 作为已聚焦控件，IME 修复类模组（IMBlocker 等）
     * 会在启用输入法前检查这一点；其他焦点状态则清除该代理焦点。
     */
    private void syncImeFocus() {
        var focused = ui().focused();
        boolean textInput = focused instanceof io.github.ssbaxys.lumina.widget.TextField;
        if (textInput) {
            if (imeProxy == null) {
                return;
            }
            if (getFocused() != imeProxy) {
                setFocused(imeProxy);
            }
            // Screen.setFocused 不一定把标志转发给控件；部分 IME 模组会直接检查
            // EditBox.isFocused()，所以这里显式同步。
            if (!imeProxy.isFocused()) {
                imeProxy.setFocused(true);
            }
            // 让代理框正好覆盖聚焦的输入框，使输入的文字出现在用户点击的位置。
            int x = Math.round(focused.screenX()) + 5;
            // 垂直偏移是在游戏内调出来的：输入框的文字绘制在元素顶部略下方；
            // IME 候选窗跟随此代理框，因此要让它对齐到文字行。
            int y = Math.round(focused.screenY()) + 4;
            int w = Math.max(1, Math.round(focused.width()));
            int h = Math.max(14, Math.round(focused.height()));
            if (imeLogX != x || imeLogY != y || imeLogW != w || imeLogH != h) {
                imeLogX = x;
                imeLogY = y;
                imeLogW = w;
                imeLogH = h;
                com.nana.musicplayer.NanaMusicPlayer.LOGGER.info(
                        "[music] ime field {} at {},{} {}x{}", focused.getClass().getSimpleName(),
                        x, y, w, h);
            }
            if (imeProxy.getX() != x || imeProxy.getY() != y
                    || imeProxy.getWidth() != w || imeProxy.getHeight() != h) {
                imeProxy.setX(x);
                imeProxy.setY(y);
                imeProxy.setWidth(w);
                imeProxy.setHeight(h);
            }
            // 让代理框文本与 searchQuery 保持一致。
            String want = PlayerWindow.searchQuery().peek();
            want = want == null ? "" : want;
            if (!imeProxy.getValue().equals(want)) {
                imeProxy.setValue(want);
            }
        } else if (imeProxy != null && getFocused() == imeProxy) {
            imeProxy.setFocused(false);
            setFocused(null);
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (Boolean.TRUE.equals(PlayerWindow.fontLoading().peek())) {
            return true;
        }
        if (BackgroundCropOverlay.isOpen()) {
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
                BackgroundCropOverlay.cancel();
            }
            return true;   // 裁切界面打开时吞掉其他按键，避免触发播放器快捷键
        }
        if (ImagePickerScreen.isOpen()
                && keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            ImagePickerScreen.requestClose();
            return true;
        }
        if (LyricEditor.isOpen()) {
            if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
                LyricEditor.close(true);
            }
            return true;   // 摆放歌词时吞掉其他所有按键
        }
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
                && PlayerWindow.closeTopmostPopup()) {
            return true;
        }
        // 输入框聚焦时 Escape 先交给输入框处理；输入框不消费时只退出输入框，
        // 不直接关闭主界面，避免输入过程中按 Esc 误关窗口。
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
                && ui().focused() instanceof TextField) {
            if (ui().keyDown(keyCode, scanCode, modifiers)) {
                return true;
            }
            ui().setFocus(null);
            return true;
        }
        // Enter 在搜索界面执行搜索，等同于点击搜索按钮。
        if ((keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER
                || keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER)
                && PlayerWindow.searchOpen().peek()) {
            SearchPanel.doSearch();
            return true;
        }
        // 没有弹窗、焦点不在输入框时，空格等同于点击播放 / 暂停按钮。
        // 上一曲 / 下一曲已禁用空格作为最终按键，这里仍只处理无修饰键的空格，避免其它组合干扰。
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE
                && modifiers == 0
                && !KeyBindings.capturing
                && !(ui().focused() instanceof TextField)
                && !PlayerWindow.hasBlockingOverlay()) {
            if (!spaceHeld) {
                spaceHeld = true;
                PlayerWindow.togglePlay();
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE) {
            spaceHeld = false;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    /**
     * 真正关闭前让窗口淡出并略微缩小。CSS 无法让元素动画消失（没有“销毁时”过渡），
     * 因此由 UI 动画器驱动。
     */
    @Override
    public void onClose() {
        if (BackgroundCropOverlay.isOpen()) {
            BackgroundCropOverlay.cancel();
            return;
        }
        // 通过标题栏按钮或打开键关闭时，和 Esc 一样要先关闭最上层弹窗。
        if (PlayerWindow.closeTopmostPopup()) {
            return;
        }
        // 真正开始关闭主界面：之后隐藏的页面容器不应被当成“容器消失”把顶雪掉到底部。
        WeatherManager.beginClosing();
        // 不要把弹窗留到下次打开窗口时。
        Toast.reset();
        PlayerWindow.resetSongMenu();
        MusicRoomPanel.savePageMemory();
        SearchPanel.reset();
        PlayerWindow.hideSettings();
        PlayerWindow.hideAbout();
        var content = ui().content();
        var window = content == null ? null : content.findById("window");
        if (closing || window == null) {
            WeatherManager.shutdown();
            super.onClose();
            return;
        }
        closing = true;
        window.animate(Styles.OPACITY).to(0f).duration(0.16f).ease(Easing.IN_CUBIC)
                .onFinish(() -> {
                    WeatherManager.shutdown();
                    super.onClose();
                }).play();
        window.animate(Styles.SCALE).to(0.97f).duration(0.16f).ease(Easing.IN_CUBIC).play();
    }
}
