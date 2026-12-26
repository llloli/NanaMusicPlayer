package com.nana.musicplayer.client.ui;

import io.github.ssbaxys.lumina.layout.Dim;
import io.github.ssbaxys.lumina.layout.FlexLayout;
import io.github.ssbaxys.lumina.node.UiElement;
import io.github.ssbaxys.lumina.node.UiRoot;
import io.github.ssbaxys.lumina.reactive.Signal;
import io.github.ssbaxys.lumina.widget.Button;
import io.github.ssbaxys.lumina.widget.Label;
import io.github.ssbaxys.lumina.widget.Panel;
import io.github.ssbaxys.lumina.widget.ScrollPanel;
import io.github.ssbaxys.lumina.widget.TextField;
import io.github.ssbaxys.lumina.widget.Window;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * 以模态 {@link Window} 显示在播放器 UI 之上的图片选择器；关闭后底层界面
 * （例如设置卡片）保持原样返回。
 */
public final class ImagePickerScreen {
    private static final float DEFAULT_W = 70f;
    private static final float DEFAULT_H = 80f;

    private static final Signal<String> PATH_TEXT = Signal.of("");
    private static final List<ImageGrid.Entry> entries = new CopyOnWriteArrayList<>();

    private static Window window;
    private static ImageGrid grid;
    private static Label status;
    private static Consumer<Path> callback;
    private static Path currentDir;
    private static Path selected;
    private static boolean loading;
    private static long drivesGeneration;

    private ImagePickerScreen() {
    }

    /** 在当前 UI 之上打开图片选择器；回调会收到选中的图片路径。 */
    public static void open(Consumer<Path> onPicked) {
        UiRoot root = PlayerWindow.uiRoot();
        if (root == null || root.content() == null) {
            return;
        }
        ImagePickerScreen.callback = onPicked;
        currentDir = rememberedDirectory();
        selected = null;
        window = null;
        grid = null;
        loading = false;

        PATH_TEXT.set(currentDir.toAbsolutePath().toString());

        TextField pathField = new TextField(PATH_TEXT);
        pathField.placeholder("输入文件夹路径");
        // 与旁边的按钮保持相同视觉高度（内边距 6 + 行高）。
        pathField.width(Dim.px(160f)).height(Dim.px(19f));
        pathField.style(b -> b
                .set(io.github.ssbaxys.lumina.style.Styles.BACKGROUND,
                        io.github.ssbaxys.lumina.render.Brush.solid(0xFFFFFFFF))
                .set(io.github.ssbaxys.lumina.style.Styles.RADIUS,
                        io.github.ssbaxys.lumina.render.Radii.all(5f)));
        Button back = new Button("←", ImagePickerScreen::goBack);
        back.style(b -> b.set(io.github.ssbaxys.lumina.style.Styles.BACKGROUND,
                io.github.ssbaxys.lumina.render.Brush.solid(0xFFFFFFFF))
                .set(io.github.ssbaxys.lumina.style.Styles.RADIUS,
                        io.github.ssbaxys.lumina.render.Radii.all(5f)));
        Button go = new Button("转到", ImagePickerScreen::goToPath);
        go.style(b -> b.set(io.github.ssbaxys.lumina.style.Styles.BACKGROUND,
                io.github.ssbaxys.lumina.render.Brush.solid(0xFFFFFFFF))
                .set(io.github.ssbaxys.lumina.style.Styles.RADIUS,
                        io.github.ssbaxys.lumina.render.Radii.all(5f)));
        Panel pathRow = Panel.box(FlexLayout.row().gap(4f)
                .align(io.github.ssbaxys.lumina.layout.Align.CENTER));
        pathRow.width(Dim.FILL).add(back, pathField, go);
        Panel topGap = Panel.box(FlexLayout.column());
        topGap.width(Dim.FILL).height(Dim.px(3f));

        grid = new ImageGrid();
        grid.listener(ImagePickerScreen::pick);
        grid.width(Dim.FILL);
        Panel gridHost = Panel.box(FlexLayout.column());
        gridHost.style(b -> b.set(io.github.ssbaxys.lumina.style.Styles.BACKGROUND,
                io.github.ssbaxys.lumina.render.Brush.solid(0xFFFFFFFF)));
        gridHost.width(Dim.FILL).add(grid);

        ScrollPanel scroll = new ScrollPanel(gridHost);
        scroll.style(b -> b.set(io.github.ssbaxys.lumina.style.Styles.BACKGROUND,
                io.github.ssbaxys.lumina.render.Brush.solid(0xFFFFFFFF)));
        scroll.width(Dim.FILL).height(Dim.FILL).grow(1f);

        status = new Label("选择一张图片");
        Button cancel = new Button("取消", ImagePickerScreen::close);
        cancel.style(b -> b.set(io.github.ssbaxys.lumina.style.Styles.BACKGROUND,
                io.github.ssbaxys.lumina.render.Brush.solid(0xFFFFFFFF))
                .set(io.github.ssbaxys.lumina.style.Styles.RADIUS,
                        io.github.ssbaxys.lumina.render.Radii.all(5f)));
        Button ok = new Button("确定", ImagePickerScreen::confirm);
        ok.style(b -> b.set(io.github.ssbaxys.lumina.style.Styles.BACKGROUND,
                io.github.ssbaxys.lumina.render.Brush.solid(0xFFFFFFFF))
                .set(io.github.ssbaxys.lumina.style.Styles.RADIUS,
                        io.github.ssbaxys.lumina.render.Radii.all(5f)));
        Panel actions = Panel.box(FlexLayout.row().gap(6f));
        actions.width(Dim.FILL).add(status.grow(1f), cancel, ok);

        Panel body = Panel.box(FlexLayout.column().gap(6f));
        body.width(Dim.FILL).height(Dim.FILL);
        body.add(topGap, pathRow, scroll, actions);

        var gameWindow = Minecraft.getInstance().getWindow();
        float screenW = gameWindow.getGuiScaledWidth();
        float screenH = gameWindow.getGuiScaledHeight();
        float w = Math.max(240f, screenW * DEFAULT_W / 100f);
        float h = Math.max(160f, screenH * DEFAULT_H / 100f);

        window = new Window("选择图片", body)
                .modal(true)
                // 近乎透明的遮罩：吞掉窗口外的点击，避免误关闭下面的设置页。
                .scrim(0x01000000)
                .minSize(240f, 160f)
                .at((screenW - w) / 2f, (screenH - h) / 2f);
        window.width(Dim.px(w)).height(Dim.px(h));
        // 文件浏览器使用纯白窗口背景。
        window.style(style -> style.set(io.github.ssbaxys.lumina.style.Styles.BACKGROUND,
                io.github.ssbaxys.lumina.render.Brush.solid(0xFFFFFFFF)));
        window.onClose(() -> {
            window = null;
            callback = null;
        });
        root.content().addChild(window);

        reload(currentDir);
    }

    /** 上次使用的文件夹仍存在时返回它，否则返回默认起始目录。 */
    private static Path rememberedDirectory() {
        String saved = com.nana.musicplayer.config.MusicPlayerConfig.imagePickerPath();
        if (saved != null && !saved.isBlank()) {
            try {
                Path path = Path.of(saved);
                if (Files.isDirectory(path)) {
                    return path;
                }
            } catch (Exception ignored) {
                // 回退到默认目录
            }
        }
        return defaultDirectory();
    }

    private static Path defaultDirectory() {
        try {
            Path home = Path.of(System.getProperty("user.home", "."));
            return Files.isDirectory(home) ? home : Path.of(".");
        } catch (Exception error) {
            return Path.of(".");
        }
    }

    /** 选择器当前是否打开。 */
    public static boolean isOpen() {
        return window != null;
    }

    /** 关闭选择器（按 Esc 时调用）。 */
    public static void requestClose() {
        close();
    }

    private static void close() {
        Window current = window;
        window = null;
        callback = null;
        if (current != null) {
            current.close();
        }
    }

    private static void pick(ImageGrid.Entry entry) {
        if (entry.directory()) {
            reload(entry.path());
            return;
        }
        selected = entry.path();
        if (grid != null) {
            grid.select(selected);
        }
        setStatus(entry.name());
    }

    private static void goBack() {
        if (currentDir == null) {
            return;
        }
        Path parent = currentDir.getParent();
        if (parent == null) {
            showDrives();
            return;
        }
        reload(parent);
    }

    /** 从磁盘根目录再往上时，列出本地磁盘根目录。 */
    private static void showDrives() {
        currentDir = null;
        selected = null;
        long generation = ++drivesGeneration;
        List<ImageGrid.Entry> drives = new ArrayList<>();
        for (java.io.File root : java.io.File.listRoots()) {
            drives.add(new ImageGrid.Entry(root.toPath(), true, root.getPath()));
        }
        PATH_TEXT.set("");
        entries.clear();
        entries.addAll(drives);
        if (grid != null) {
            grid.entries(drives);
            grid.select(null);
        }
        setStatus(drives.isEmpty() ? "未找到磁盘驱动器" : "选择磁盘");

        // 网络驱动器不可达时读取卷标可能阻塞：放到后台线程解析，完成后替换显示名。
        Thread thread = new Thread(() -> {
            java.util.Map<Path, String> labels = new java.util.HashMap<>();
            for (java.io.File root : java.io.File.listRoots()) {
                try {
                    String display = javax.swing.filechooser.FileSystemView.getFileSystemView()
                            .getSystemDisplayName(root);
                    if (display != null && !display.isBlank()) {
                        labels.put(root.toPath(), display);
                    }
                } catch (Throwable ignored) {
                    // 保留原始盘符
                }
            }
            java.util.Map<Path, String> resolved = labels;
            Minecraft.getInstance().execute(() -> {
                if (generation != drivesGeneration || currentDir != null) {
                    return;   // 期间用户已经切换了目录
                }
                List<ImageGrid.Entry> updated = new ArrayList<>(entries.size());
                for (ImageGrid.Entry entry : entries) {
                    String label = resolved.get(entry.path());
                    updated.add(label == null ? entry
                            : new ImageGrid.Entry(entry.path(), true, label));
                }
                entries.clear();
                entries.addAll(updated);
                if (grid != null) {
                    grid.entries(updated);
                    grid.select(null);
                }
            });
        }, "nanamusicplayer-drive-labels");
        thread.setDaemon(true);
        thread.start();
    }

    private static void goToPath() {
        String text = PATH_TEXT.peek();
        if (text == null || text.isBlank()) {
            return;
        }
        try {
            Path path = Path.of(text.trim());
            if (Files.isDirectory(path)) {
                reload(path);
            } else {
                setStatus("不是文件夹：" + text);
            }
        } catch (Exception error) {
            setStatus("路径无效：" + text);
        }
    }

    private static void confirm() {
        if (selected == null || !Files.isRegularFile(selected)) {
            setStatus("请先选择一张图片");
            return;
        }
        Path parent = selected.getParent();
        if (parent != null) {
            com.nana.musicplayer.config.MusicPlayerConfig.setImagePickerPath(
                    parent.toAbsolutePath().toString());
        }
        Consumer<Path> result = callback;
        callback = null;
        if (result != null) {
            result.accept(selected);
        }
        close();
    }

    private static void reload(Path directory) {
        if (loading || directory == null) {
            return;
        }
        loading = true;
        setStatus("正在读取…");
        Path target = directory;
        Thread thread = new Thread(() -> {
            List<ImageGrid.Entry> result = new ArrayList<>();
            try (Stream<Path> stream = Files.list(target)) {
                result = stream
                        .filter(path -> Files.isDirectory(path) || isImage(path))
                        .sorted(Comparator
                                .comparing((Path path) -> !Files.isDirectory(path))
                                .thenComparing(path -> path.getFileName().toString(),
                                        String.CASE_INSENSITIVE_ORDER))
                        .map(path -> new ImageGrid.Entry(path, Files.isDirectory(path),
                                path.getFileName().toString()))
                        .toList();
            } catch (Exception ignored) {
                result = new ArrayList<>();
            }
            List<ImageGrid.Entry> snapshot = result;
            Minecraft.getInstance().execute(() -> {
                currentDir = target;
                entries.clear();
                entries.addAll(snapshot);
                PATH_TEXT.set(target.toAbsolutePath().toString());
                selected = null;
                if (grid != null) {
                    grid.entries(snapshot);
                    grid.select(null);
                }
                setStatus(snapshot.isEmpty() ? "这个文件夹里没有图片" : "选择一张图片");
                loading = false;
            });
        }, "nanamusicplayer-image-picker");
        thread.setDaemon(true);
        thread.start();
    }

    private static boolean isImage(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg")
                || name.endsWith(".webp") || name.endsWith(".gif") || name.endsWith(".bmp");
    }

    private static void setStatus(String text) {
        if (status != null) {
            status.text(text);
        }
    }
}
