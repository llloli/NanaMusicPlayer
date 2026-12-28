package com.nana.musicplayer.client.lyric;

import com.nana.musicplayer.NanaMusicPlayer;
import com.nana.musicplayer.client.ui.LyricEditor;
import com.nana.musicplayer.client.ui.LyricPositionEditor;
import com.nana.musicplayer.config.MusicPlayerConfig;
import com.nana.musicplayer.music.CoverColors;
import com.nana.musicplayer.music.LyricManager;
import com.nana.musicplayer.music.MusicLibrary;
import com.nana.musicplayer.music.QrcLyric;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.util.List;

/**
 * 歌词 HUD：围绕当前正在播放的句子，显示一叠左对齐的歌词行。
 *
 * <p>所有字形由 {@link LyricLineRenderer} 通过字体无关的 GlyphSource 路径绘制：优先使用
 * Caxton 字形图集，未安装 Caxton 时回退到 Minecraft 自身的字体图集。填充、渐变和内发光
 * 由字形着色器处理，外发光与描边则由 {@link LyricGlowRenderer} 通过全屏通道完成。
 * 字号、透明度、行数、间距和位置均可在设置界面中调整。</p>
 */
public final class LyricHud {

    /** 碎片预设保留旧的整体块切换动画。 */
    private static int animatedIndex = -1;
    private static long switchAtNanos = 0L;
    private static final long SWITCH_ANIM_MS = 350L;

    // 水波预设：可见行是可变高度块，目标间距固定。
    // 每个块保留自己的弹簧偏移并回弹到目标位置；连续快速切句会改用块栈的快速路径，
    // 避免偏移累积。
    private static final LyricBlockStack WATER_STACK = new LyricBlockStack();
    /** 已从当前行退到上下文、仍需保留逐字上移/拉伸姿态的行。 */
    private static final java.util.Map<Integer, RetiredWaterMotion> RETIRED_WATER_MOTIONS =
            new java.util.HashMap<>();
    private static LeavingTop leavingTop;
    private static WaterSnapshot previousWaterSnapshot;
    private static WaterSnapshot waterTransitionSnapshot;
    private static long waterTransitionStartNanos;
    private static final float NEW_LINE_FADE_SEC = 0.30f;
    private static final float WATER_TRANSITION_SEC = 0.32f;
    /** 单行水波模式仍保留旧行为：退场行原地不动，只做淡出。 */
    private static RowSnapshot previousTopRow;
    private static RowSnapshot fadingTopRow;
    private static int singleFadeLine = -1;
    private static long singleFadeStartNanos;
    private static final long SINGLE_FADE_MS = 300L;
    private static String shownLyricMid = "";

    // 逐字符弹簧运动。水波不再移动字符基线，而是通过垂直拉伸表现（底边固定）；
    // 已唱到的字符由独立的提升弹簧上移 LIFT_PX。
    private static final float WAVE_REST_PX = 0.5f;
    /** 每个全角字符的启动间隔（秒）；ASCII 半角字符使用其一半。 */
    private static final float WAVE_DELAY_SEC = 0.03f;
    private static final float WAVE_HALF_CHAR_DELAY_SEC = WAVE_DELAY_SEC * 0.5f;
    /** 水波初速度；正冲量让弹簧一开始就向下运动，立即产生压缩。 */
    private static final float WAVE_IMPULSE = 25f;
    /** 水波弹簧刚度，控制来回速度；数值越小，向下回摆后再向上的速度越慢。 */
    private static final float WAVE_STIFFNESS = 40f;
    /** 水波弹簧阻尼；越大，回摆衰减越快。 */
    private static final float WAVE_DAMPING = 5f;
    private static final float LIFT_PX = -1f;
    private static final float LIFT_STIFFNESS = 40f;
    private static final float LIFT_DAMPING = 12f;
    /** 水波向下压缩的换算系数；参考高度见 WAVE_REFERENCE_HEIGHT。 */
    private static final float WAVE_DOWN_STRETCH_FACTOR = 1.0f;
    private static final float WAVE_REFERENCE_HEIGHT = 26f;
    private static int motionLineIndex = -1;
    private static long motionStartNanos;
    private static long motionLastNanos;
    private static float[] motionWavePos;
    private static float[] motionWaveVel;
    private static float[] motionLiftPos;
    private static float[] motionLiftVel;
    private static float[] motionOffsets;
    private static float[] motionStretch;
    private static boolean[] motionKicked;

    private static final float FRAGMENT_STIFFNESS = 60;//入场拼接速度数值越大越快
    private static final float FRAGMENT_DAMPING = 10f;//入场回弹程度，数值越小越q弹
    private static final float FRAGMENT_SCALE_STIFFNESS = 0f;
    private static final float FRAGMENT_IDLE_STIFFNESS = 10f;//待机弹簧跟随速度
    private static final float FRAGMENT_IDLE_DAMPING = 16f;//待机回弹
    private static final float FRAGMENT_EXIT_STIFFNESS = 10f;//退场弹簧速度
    private static final float FRAGMENT_EXIT_DAMPING = 12f;//退场弹簧回弹

    private static final float FADE_IN_SEC = 0.1f;
    private static final float FADE_OUT_SEC = 3f;
    /** 碎片歌词比音频位置提前这么多显示。 */
    private static final long LYRIC_ADVANCE_MS = 500L;
    /**
     * 正文前预览的行时长压缩基准：参考时长 2 秒的行按 4 倍速显示。
     * 行越长压缩得越多、行越短压缩得越少，但每行都会加速；到正文后恢复正常时间轴。
     */
    private static final float NON_BODY_REFERENCE_SECONDS = 2f;
    private static final float NON_BODY_REFERENCE_SPEED = 4f;
    /** 正文前预览时，行级切换 / 单行淡入缩短到的时长；正文仍使用正常时长。 */
    private static final long NON_BODY_SWITCH_MS = 120L;
    private static final long FRAGMENT_ANTICIPATE_MS = 200L;
    private static final float GRADIENT_PASS_FALLBACK_MS = 350f;
    private static int gradientPassLine = -1;
    private static int gradientPassRow = -1;
    private static long gradientPassStartNanos;
    private static float gradientPassDurationMs = GRADIENT_PASS_FALLBACK_MS;
    private static int fadeLineIndex = -1;
    private static long fadeInStartNanos;
    private static long fadeOutStartNanos;
    private static int fragmentLineIndex = -1;
    private static long fragmentLastNanos;
    private static String fragmentPreset;
    private static LyricGlyphMotion fragmentMotion;
    private static float[] fragmentScatterX;
    private static float[] fragmentScatterY;
    private static float[] fragmentScatterZ;
    private static float[] fragmentScatterRotX;
    private static float[] fragmentScatterRotY;
    private static float[] fragmentScatterRotZ;
    private static float[] fragmentScatterScale;
    private static float[] fragmentVelX;
    private static float[] fragmentVelY;
    private static float[] fragmentVelZ;
    private static float[] fragmentVelRotX;
    private static float[] fragmentVelRotY;
    private static float[] fragmentVelRotZ;
    private static float[] fragmentVelScale;

    private static final float FRAGMENT_ENTRY_MS = 400f;
    private static final float FRAGMENT_ENTRY_STAGGER_SEC = 0.05f;
    private static final float FRAGMENT_EXIT_STAGGER_SEC = 0.02f;//退场逐字间隔
    private static final float FRAGMENT_EXIT_MS = 1000f;//退场淡出时长
    private static final float FRAGMENT_IDLE_MIN_MS = 100f;//待机切换效果最小时间
    private static final float FRAGMENT_IDLE_MAX_MS = 800f;//待机切换效果最大时间
    private static final float FRAGMENT_IDLE_X = 0.1f;//待机字符左右限制
    private static final float FRAGMENT_IDLE_Y = 1f;//待机字符上下限制
    private static final float FRAGMENT_IDLE_Z = 15f;//待机字符前后限制
    private static final float FRAGMENT_IDLE_SCALE = 0.15f;//待机随机大小
    private static final float FRAGMENT_SCATTER_X = 100f;//入场随机范围宽度
    private static final float FRAGMENT_SCATTER_Y = 100f;//入场随机范围高度
    private static final float FRAGMENT_SCATTER_Z = 300f;//入场随机范围深度
    private static final float FRAGMENT_ENTRY_ROTATION = 15f;//入场随机旋转角度
    private static int fragmentTextLength;
    private static long fragmentStartNanos;
    private static List<String> fragmentSegments = List.of();
    private static List<String> fragmentTranslationRows = List.of();
    private static int fragmentColor = 0xFFFFFF;
    private static float fragmentTopY;
    private static float fragmentLeftX;
    private static float fragmentExitTopY;
    private static float fragmentExitTranslationTop;
    private static float fragmentExitLeftX;
    private static float fragmentLineHeight;
    private static float fragmentSpacing;
    private static float fragmentTranslationTop;
    private static float fragmentTranslationHeight;
    private static float[] fragmentIdleX;
    private static float[] fragmentIdleY;
    private static float[] fragmentIdleZ;
    private static float[] fragmentIdleScale;
    private static float[] fragmentEntryRotX;
    private static float[] fragmentEntryRotY;
    private static float[] fragmentEntryRotZ;
    private static long[] fragmentNextIdle;
    private static java.util.Random fragmentRandom = new java.util.Random();
    private static final List<FragmentExit> fragmentExits = new java.util.ArrayList<>();
    private static LyricEffects fragmentEffectSnapshot = LyricEffects.NONE;
    private static LyricEffects fragmentFillEffects = LyricEffects.NONE;
    private static List<LyricEffects> fragmentRowEffects = List.of();
    private static int fragmentSungSnapshot;
    private static int fragmentUnsungSnapshot;
    private static int fragmentTranslationSnapshot;
    private static int fragmentGlowColor;
    private static float fragmentGlowRadius;
    private static float fragmentGlowStrength;
    private static float fragmentOutlineWidth;
    private static float fragmentOutlineOpacity;

    /** 设置后，歌词块绘制在此位置，而不是配置的位置。 */
    private static boolean editorOverride;
    private static float editorX;
    private static float editorY;

    /** 在自定义位置绘制歌词块（供位置编辑器使用）。 */
    public static void setEditorPosition(float x, float y) {
        editorOverride = true;
        editorX = x;
        editorY = y;
    }

    public static void clearEditorPosition() {
        editorOverride = false;
    }

    /** 最近一次布局得到的块矩形，供位置编辑器绘制外框。 */
    private static int blockLeft, blockTop, blockRight, blockBottom;

    private LyricHud() {
    }

    /** 每帧由 HUD 阶段调用。 */
    public static void render(GuiGraphics graphics) {
        render(graphics, false);
    }

    /** 绘制歌词；{@code force} 绕过“没有打开界面”的检查。 */
    public static void render(GuiGraphics graphics, boolean force) {
        var minecraft = Minecraft.getInstance();
        if (minecraft.options.hideGui) {
            return;
        }
        // 位置编辑器打开时跳过常规 HUD 绘制，避免两个块重叠；编辑器通过 force 自行绘制。
        if (!force && (LyricEditor.isOpen() || minecraft.screen instanceof LyricPositionEditor)) {
            return;
        }
        // 普通 HUD 模式下由“显示歌词”开关决定；位置编辑器使用强制绘制。
        if (!force && !MusicPlayerConfig.lyrics()) {
            return;
        }
        var player = MusicLibrary.get().player();
        String lyricMid = LyricManager.currentMid();
        if (!lyricMid.equals(shownLyricMid)) {
            shownLyricMid = lyricMid;
            resetLineTransition();
        }
        var lyric = LyricManager.current();
        // 暂停视为“仍在显示”：歌词冻结在当前行。只有播放器停止或歌词为空时才隐藏 HUD。
        boolean playing = (player.isPlaying() || player.isPaused()) && !lyric.isEmpty();
        int index;
        List<QrcLyric.Line> lines;
        QrcLyric.Line line;
        String text;
        // 正文前（或没有找到正文时）只做快速展示，不启用渐变 / 逐字效果。
        boolean plainIntro = false;
        boolean useFragments = "fragments".equalsIgnoreCase(MusicPlayerConfig.lyricPreset());
        long progressMs = (long) (player.position() * 1000f);
        // 3D 碎片和水波都提前 500 ms 取位置，让切句准备提前进行。
        long positionMs = progressMs
                + (useFragments ? LYRIC_ADVANCE_MS : 500L);
        if (force) {
            // 编辑器始终显示占位歌词，即使正在播放歌曲，这样外框反映的是配置的容器而不是当前行。
            int visible = useFragments ? 1 : MusicPlayerConfig.lyricLines();
            int maxChars = MusicPlayerConfig.lyricMaxChars();
            lines = previewLines(visible, maxChars);
            index = (visible - 1) / 2;
            line = lines.get(index);
            text = line.text();
            playing = false;
        } else if (playing) {
            lines = lyric.lines();
            int bodyStart = lyric.bodyStartIndex();
            boolean hasBody = bodyStart < lines.size();
            long firstStartMs = lines.isEmpty() ? 0L : lines.get(0).startMs();
            boolean preview = hasBody && bodyStart > 0
                    && positionMs >= firstStartMs
                    && positionMs < lines.get(bodyStart).startMs();
            if (preview) {
                // 每行按自己的总时长生成一个加速后的停留时间，再逐行顺序展示；
                // 行越长加速越多。追上正文后停在该行等待实际演唱时间。
                long elapsed = positionMs - firstStartMs;
                long cursor = 0L;
                index = bodyStart;
                for (int i = 0; i < bodyStart; i++) {
                    long segment = nonBodyPreviewDurationMs(lines, i);
                    if (elapsed < cursor + segment) {
                        index = i;
                        break;
                    }
                    cursor += segment;
                }
            } else {
                index = lyric.lineIndexAt(positionMs);
                if (index < 0) {
                    return;
                }
            }
            plainIntro = !hasBody || preview;
            if (playing && !plainIntro && index >= 0) {
                // 当前句已经唱完但下一句还没到时间：提前切到下一句，让两种预设
                // 都先完成切句准备，而不是停在已唱完的旧句上等待。
                index = advanceCompletedLine(lines, index, progressMs);
            }
            line = lines.get(index);
            text = line.text();
        } else {
            return;
        }
        if (text.isEmpty()) {
            return;
        }
        // 先确定颜色调色板：封面取色或手动颜色都统一为同一套 Palette。
        boolean noCover = !CoverColors.hasCurrentCover();
        boolean followCover = !noCover && MusicPlayerConfig.lyricFollowCover();
        int manualColor = MusicPlayerConfig.lyricColor();
        CoverColors.Palette coverPalette = followCover
                ? CoverColors.currentPalette() : CoverColors.fromBase(manualColor);
        // 下一句可能在上一句唱完后被提前选中以准备块。在其真正开始前仍只是准备状态：
        // 水波不启用逐字效果；3D 碎片仍展示 3D 样式，但进度为 0。
        boolean lineStarted = !playing || progressMs >= line.startMs();
        boolean linePreparing = playing && !plainIntro && !lineStarted;
        SungInfo sung;
        if (plainIntro) {
            // 正文前预览统一显示整行当前色，不再按封面类型做特殊处理。
            sung = new SungInfo(text.length(), "", 0f);
        } else if (playing && lineStarted) {
            sung = sungInfo(line, progressMs, text.length());
        } else {
            sung = new SungInfo(0, "", 0f);
        }
        int fullChars = Math.min(sung.fullChars(), text.length());
        SungInfo sungAhead = plainIntro
                ? sung
                : playing && lineStarted
                ? sungInfo(line, progressMs + FRAGMENT_ANTICIPATE_MS, text.length())
                : sung;
        int fragmentFullChars = Math.min(sungAhead.fullChars(), text.length());
        float lineAlpha = 1f;
        float[] charMotion = null;
        var font = minecraft.font;
        int screenWidth = minecraft.getWindow().getGuiScaledWidth();
        int screenHeight = minecraft.getWindow().getGuiScaledHeight();
        float lyricScale = MusicPlayerConfig.lyricFontScale();
        // 碎片预设是单行效果，忽略行数设置。
        int visible = useFragments ? 1 : MusicPlayerConfig.lyricLines();
        int maxChars = MusicPlayerConfig.lyricMaxChars();
        int scaledLineHeight = Math.round(font.lineHeight * lyricScale);
        int contextHeight = scaledLineHeight;
        int lineGap = MusicPlayerConfig.lyricLineGap();
        int lineStep = contextHeight + lineGap;
        float translationScale = MusicPlayerConfig.lyricTranslationScale();
        int translationLineHeight = Math.round(font.lineHeight * translationScale);

        // 固定槽位数量，使首行/末行时块高度保持稳定。
        int up = (visible - 1) / 2;
        int down = visible - 1 - up;

        // 过长的行会折到额外行：CJK 在字符间断行，拉丁文本只在单词间断行
        // （单词不会被拆开，除非它单独超过宽度）。
        List<String> segments = wrapLine(text, maxChars);
        if (segments.isEmpty()) {
            segments.add(text);
        }
        List<String> currentTranslation = lineTranslationRows(line, maxChars);
        int currentTranslationHeight = currentTranslation.isEmpty()
                ? 0 : currentTranslation.size() * translationLineHeight + 1;
        int currentBlockHeight = segments.size() * scaledLineHeight + currentTranslationHeight;

        if (!LyricLineRenderer.available()) {
            // Caxton 优先，缺失时由 vanilla 字形源回退；两条路径都无法初始化时才放弃绘制。
            return;
        }
        // 高亮行字符间距固定为 0，不再提供设置。
        float vectorSpacing = 0f;
        // 容器宽度只由配置的最大字符数和行高决定，不随 Caxton / vanilla 字体切换变化；
        // 实际字形宽度只在绘制文字和计算渐变边界时测量。
        float blockWidth = maxChars * scaledLineHeight;
        String position = MusicPlayerConfig.lyricPosition();
        int horizontal = position.endsWith("_left") ? 0 : position.endsWith("_right") ? 2 : 1;
        int vertical = position.startsWith("top") ? 0 : position.startsWith("middle") ? 1 : 2;
        float blockX;
        float blockY;
        if (editorOverride) {
            blockX = editorX;
            blockY = editorY;
        } else {
            blockX = switch (horizontal) {
                case 0 -> 8f;
                case 2 -> screenWidth - blockWidth - 8f;
                default -> (screenWidth - blockWidth) / 2f;
            };
            // 名义垂直锚点。水波模式下会根据当前行上方各块的实际高度调整栈顶位置，
            // 使当前块的第一个文本行始终落在 blockY + up*lineStep，即使上方行换行
            // 或增加翻译行。
            int layoutHeight = useFragments ? scaledLineHeight
                    : (visible - 1) * lineStep + scaledLineHeight + lineGap;
            blockY = switch (vertical) {
                case 0 -> 8f;
                case 1 -> (screenHeight - layoutHeight) / 2f;
                default -> screenHeight - layoutHeight - 16f;
            };
            blockX += screenWidth * MusicPlayerConfig.lyricOffsetX() / 100f;
            blockY += screenHeight * MusicPlayerConfig.lyricOffsetY() / 100f;
        }

        // 最终行位置，不含碎片预设入场块的偏移。
        float targetLineTopY = blockY;
        float stackTop = blockY;
        // 碎片预设保留原来的整块切换；水波会构建可变高度的块窗口，
        // 并让每个块以弹簧动画移动到各自目标位置。
        if (useFragments) {
            WATER_STACK.reset();
            leavingTop = null;
            previousTopRow = null;
            fadingTopRow = null;
            previousWaterSnapshot = null;
            waterTransitionSnapshot = null;
            waterTransitionStartNanos = 0L;
            RETIRED_WATER_MOTIONS.clear();
            if (animatedIndex != index) {
                animatedIndex = index;
                switchAtNanos = System.nanoTime();
            }
            long switchMs = plainIntro ? NON_BODY_SWITCH_MS : SWITCH_ANIM_MS;
            float transition = Math.min(1f,
                    (System.nanoTime() - switchAtNanos) / (switchMs * 1_000_000f));
            float eased = 1f - (1f - transition) * (1f - transition) * (1f - transition);
            blockY += (1f - eased) * lineStep;
            stackTop = blockY;
        } else {
            LyricBlockStack.Block previousTopBlock = WATER_STACK.blockAt(0);
            float previousTopY = WATER_STACK.top(0);
            LyricBlockStack.Block previousSecondBlock = WATER_STACK.blockAt(1);
            float previousSecondY = WATER_STACK.top(1);
            boolean hadWaterBlocks = !WATER_STACK.blocks().isEmpty();
            List<LyricBlockStack.Block> blocks = buildWaterBlocks(lines, index, visible, up,
                    segments, currentTranslation, maxChars, contextHeight,
                    scaledLineHeight, translationLineHeight);
            // 锚定当前块的第一个文本行，而不是栈顶。当前行上方的高度可能变化
            // （换行/翻译），因此整体偏移栈顶，使当前行始终停在配置的位置。
            float anchorY = blockY + up * lineStep;
            float aboveTotal = 0f;
            for (int slot = 0; slot < up && slot < blocks.size(); slot++) {
                aboveTotal += blocks.get(slot).height() + lineGap;
            }
            stackTop = anchorY - aboveTotal;
            WATER_STACK.update(blocks, up, stackTop, lineGap, index, System.nanoTime(),
                    force);
            if (WATER_STACK.lineChangedThisFrame()) {
                leavingTop = null;
                waterTransitionSnapshot = null;
                if (up > 0 && hadWaterBlocks && previousTopBlock != null
                        && !previousTopBlock.placeholder()
                        && !containsLine(WATER_STACK.blocks(),
                                previousTopBlock.lineIndex())) {
                    int anchorLine = previousSecondBlock != null
                            && !previousSecondBlock.placeholder()
                            ? previousSecondBlock.lineIndex() : Integer.MIN_VALUE;
                    float topToSecond = previousSecondBlock != null
                            && !previousSecondBlock.placeholder()
                            ? previousSecondY - previousTopY - previousTopBlock.height()
                            : lineGap;
                    leavingTop = new LeavingTop(previousTopBlock, previousTopY,
                            anchorLine, topToSecond);
                }
                if (!force && !plainIntro && visible > 1
                        && previousWaterSnapshot != null
                        && previousWaterSnapshot.lineIndex() < index
                        && WATER_STACK.slotOfLine(previousWaterSnapshot.lineIndex()) >= 0) {
                    waterTransitionSnapshot = previousWaterSnapshot;
                    waterTransitionStartNanos = System.nanoTime();
                    // 先记录，保证过渡结束后上下文行仍保留这 1px 上移；
                    // 过渡期间该行本身由快照绘制，上下文块会跳过它。
                    rememberRetiredWaterMotion(previousWaterSnapshot);
                }
            }
        }
        int blockHeight = useFragments ? currentBlockHeight
                : Math.round(WATER_STACK.totalHeight(lineGap));
        blockLeft = Math.round(blockX);
        blockTop = Math.round(stackTop);
        blockRight = Math.round(blockX + blockWidth);
        blockBottom = Math.round(stackTop + blockHeight);

        // 每个歌词行都从块的左边缘开始。
        float vectorLeft = blockX;
        // 颜色源统一来自 Palette：封面取色或手动颜色都已经封装为底色、进度色和渐变三段色。
        int baseColor = coverPalette.base();
        int progressColor = coverPalette.progress();
        int lyricColor = baseColor;
        // 外发光/泛光使用进度色：普通调色板二者相同；灰阶调色板的底色是浅灰、
        // 进度色是深灰，若仍用浅灰发光，未唱部分和发光颜色接近，会看起来只有
        // 高亮行唱完、切到下一行时泛光才突然出现。这里与切句快照使用的sungColor保持一致。
        int glowColor = progressColor;
        // 正文前预览统一显示底色；普通调色板的底色与进度色相同，不受影响，
        // 灰阶等双色方案在预览阶段不会提前出现深色进度。
        int sungColor = 0xFF000000 | (plainIntro ? baseColor : progressColor);
        // 上下文行和翻译跟随底色，只是更暗。
        int contextAlpha = Math.round(Math.max(0f,
                Math.min(1f, MusicPlayerConfig.lyricContextAlpha())) * 255f);
        int contextColor = (contextAlpha << 24) | baseColor;
        int translationAlpha = Math.round(Math.max(0f,
                Math.min(1f, MusicPlayerConfig.lyricTranslationAlpha())) * 255f);
        int translationColor = (translationAlpha << 24) | baseColor;
        if (useFragments && lineAlpha < 1f) {
            int alpha = Math.round(((translationColor >>> 24) & 0xFF) * lineAlpha);
            translationColor = (alpha << 24) | (translationColor & 0xFFFFFF);
        }
        int unsungAlpha = Math.round(Math.max(0f,
                Math.min(1f, MusicPlayerConfig.lyricUnsungAlpha())) * 255f);
        int unsungColor = (unsungAlpha << 24) | baseColor;

        boolean gradientOn = MusicPlayerConfig.lyricGradient();
        int gradientDark = coverPalette.gradientDark();
        int gradientMid = coverPalette.gradientMid();
        int gradientEnd = coverPalette.gradientEnd();
        LyricEffects currentEffects = new LyricEffects(lyricColor,
                0f, 0f,
                MusicPlayerConfig.lyricInnerGlowWidth(),
                MusicPlayerConfig.lyricInnerGlowOpacity(),
                false, 0, 0, 0, 0f, 0f, 0f);

        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);

        int currentSlot = useFragments ? 0 : up;
        boolean singleLineFade = !useFragments && visible == 1;
        float singleFadeAlpha = 1f;
        if (singleLineFade) {
            leavingTop = null;
            waterTransitionSnapshot = null;
            if (singleFadeLine != index) {
                singleFadeLine = index;
                singleFadeStartNanos = System.nanoTime();
                // 退场行保持不动，只有透明度变化。
                fadingTopRow = previousTopRow;
            }
            long fadeMs = plainIntro ? NON_BODY_SWITCH_MS : SINGLE_FADE_MS;
            singleFadeAlpha = Math.min(1f,
                    (System.nanoTime() - singleFadeStartNanos)
                            / (fadeMs * 1_000_000f));
        } else {
            singleFadeLine = -1;
        }
        // 水波：正文前的预览阶段、块栈稳定前和当前行真正开始前，都只显示朴素样式，
        // 不启用逐字水波、渐变、描边或发光，等正文正式开始时再启用。
        // 碎片不受正文预览和行准备等待的限制，始终保留 3D 入场/退场样式。
        boolean stackSettled = useFragments || WATER_STACK.isSettled();
        boolean effectsReady = stackSettled
                && (useFragments || (!plainIntro && !linePreparing));
        if (!useFragments && effectsReady && !plainIntro) {
            charMotion = updateMotion(index, text, fullChars,
                    scaledLineHeight / WAVE_REFERENCE_HEIGHT);
        }
        currentEffects = currentEffects.withInnerGlow(
                effectsReady ? currentEffects.innerGlowOpacity() : 0f);
        float currentY = useFragments ? blockY : WATER_STACK.currentTop();
        long waterNow = System.nanoTime();
        float currentEntryAlpha = useFragments || singleLineFade ? 1f
                : WATER_STACK.enterAlpha(currentSlot, waterNow, NEW_LINE_FADE_SEC);

        if (singleLineFade) {
            drawStationarySnapshot(graphics, fadingTopRow, 1f - singleFadeAlpha,
                    vectorLeft, blockWidth);
        } else if (!useFragments && leavingTop != null) {
            // 旧行不再单独用计时器淡出，而是跟随块栈顶部实际的上移进度淡化。
            // 快速切句时块栈移动得快，旧行也会同步上移并更快淡出，不会留在原地。
            LeavingTop leaving = leavingTop;
            int anchorSlot = leaving.anchorLineIndex() >= 0
                    ? WATER_STACK.slotOfLine(leaving.anchorLineIndex()) : -1;
            if (anchorSlot < 0) {
                anchorSlot = 0;
            }
            float gap = leaving.topToSecond();
            float y = WATER_STACK.top(anchorSlot) - leaving.block().height() - gap;
            float targetY = WATER_STACK.targetTop(anchorSlot)
                    - leaving.block().height() - gap;
            float travel = leaving.startY() - targetY;
            float progress = travel > 0.001f
                    ? Math.max(0f, Math.min(1f, (leaving.startY() - y) / travel))
                    : 1f;
            if (progress >= 1f) {
                leavingTop = null;
            } else {
                float fade = 1f - progress;
                drawContextBlock(graphics, leaving.block(), y,
                        vectorLeft, withAlpha(contextColor, fade),
                        withAlpha(translationColor, fade), index, blockWidth);
            }
        }

        // 当前块上方的上下文块，从上到下。占位块保留正常槽位高度，
        // 但从不绘制。
        if (!useFragments) {
            for (int slot = 0; slot < currentSlot; slot++) {
                LyricBlockStack.Block block = WATER_STACK.blockAt(slot);
                if (block != null && !block.placeholder()
                        && (waterTransitionSnapshot == null
                        || block.lineIndex() != waterTransitionSnapshot.lineIndex())) {
                    float alpha = WATER_STACK.enterAlpha(slot, waterNow, NEW_LINE_FADE_SEC);
                    drawContextBlock(graphics, block, WATER_STACK.top(slot), vectorLeft,
                            withAlpha(contextColor, alpha),
                            withAlpha(translationColor, alpha), index, blockWidth);
                }
            }
        }

        // 翻译直接放在当前行下方。
        if (!useFragments && !currentTranslation.isEmpty()) {
            int color = singleLineFade
                    ? withAlpha(translationColor, singleFadeAlpha) : translationColor;
            color = withAlpha(color, currentEntryAlpha);
            float translationY = currentY + segments.size() * scaledLineHeight + 1;
            for (String rowText : currentTranslation) {
                float rowLeft = waterRowLeft(rowText, vectorLeft, blockWidth,
                        translationLineHeight, 0f);
                LyricLineRenderer.drawSegments(graphics, List.of(rowText), rowLeft,
                        translationY, translationLineHeight, 0f, LyricEffects.NONE,
                        Integer.MAX_VALUE, color, color);
                translationY += translationLineHeight;
            }
        }

        // 当前块下方的上下文块，从上到下。
        if (!useFragments) {
            for (int slot = currentSlot + 1; slot < WATER_STACK.blocks().size(); slot++) {
                LyricBlockStack.Block block = WATER_STACK.blockAt(slot);
                if (block != null && !block.placeholder()
                        && (waterTransitionSnapshot == null
                        || block.lineIndex() != waterTransitionSnapshot.lineIndex())) {
                    float alpha = WATER_STACK.enterAlpha(slot, waterNow, NEW_LINE_FADE_SEC);
                    drawContextBlock(graphics, block, WATER_STACK.top(slot), vectorLeft,
                            withAlpha(contextColor, alpha),
                            withAlpha(translationColor, alpha), index, blockWidth);
                }
            }
        }
        if (!useFragments) {
            if (singleLineFade) {
                previousTopRow = new RowSnapshot(List.copyOf(segments),
                        List.copyOf(currentTranslation), currentY, scaledLineHeight,
                        translationLineHeight, sungColor);
            } else {
                previousTopRow = null;
            }
            if (!singleLineFade) {
                fadingTopRow = null;
            }
        } else {
            previousTopRow = null;
            fadingTopRow = null;
            leavingTop = null;
        }
        int lineHeightPx = Math.round(font.lineHeight * lyricScale);

        float vectorLetterSpacing = vectorSpacing;

        LyricGlyphMotion glyphMotion;
        if (useFragments && effectsReady) {
            fragmentColor = sungColor & 0xFFFFFF;
            fragmentExitTopY = targetLineTopY;
            fragmentExitTranslationTop = targetLineTopY
                    + segments.size() * scaledLineHeight + 1;
            fragmentExitLeftX = vectorLeft;
            glyphMotion = updateFragments(index, text.length(), fragmentFullChars, segments,
                    currentTranslation, vectorLeft, currentY, lineHeightPx,
                    vectorLetterSpacing,
                    currentY + segments.size() * scaledLineHeight + 1,
                    translationLineHeight);
        } else {
            glyphMotion = new LyricGlyphMotion(text.length());
            if (charMotion != null) {
                int copy = Math.min(charMotion.length, glyphMotion.length());
                System.arraycopy(charMotion, 0, glyphMotion.offsetY, 0, copy);
                if (motionStretch != null) {
                    System.arraycopy(motionStretch, 0, glyphMotion.stretchY, 0,
                            Math.min(copy, motionStretch.length));
                }
            }
        }
        if (!useFragments) {
            glyphMotion.alpha = lineAlpha * (singleLineFade ? singleFadeAlpha : 1f)
                    * currentEntryAlpha;
        }
        float lineWidth = 0f;
        for (String row : segments) {
            lineWidth = Math.max(lineWidth,
                    LyricLineRenderer.measureText(row, lineHeightPx, vectorLetterSpacing));
        }
        if (lineWidth <= 0f) {
            lineWidth = blockWidth;
        }
        glyphMotion.cameraX = vectorLeft + lineWidth * 0.5f;
        glyphMotion.cameraY = currentY + currentBlockHeight * 0.5f;

        if (useFragments) {
            fragmentEffectSnapshot = currentEffects;
            fragmentSungSnapshot = sungColor;
            fragmentUnsungSnapshot = unsungColor;
            fragmentTranslationSnapshot = translationColor;
            fragmentGlowColor = glowColor;
            fragmentGlowRadius = MusicPlayerConfig.lyricGlowRadius();
            fragmentGlowStrength = MusicPlayerConfig.lyricGlowStrength();
            fragmentOutlineWidth = MusicPlayerConfig.lyricOutlineWidth()
                    * (lineHeightPx / 18f);
            fragmentOutlineOpacity = MusicPlayerConfig.lyricOutlineOpacity();
            updateFragmentExits();
            // 退场的碎片位于新高亮行下方。
            drawFragmentExits(graphics);
        } else {
            fragmentExits.clear();
        }

        // 描边作为单张字形 alpha 遮罩渲染：先膨胀一次遮罩，再用单一纯色合成。
        // 这样避免把字形绕圈多次盖章时重叠边缘产生杂色。
        float outlineWidth = MusicPlayerConfig.lyricOutlineWidth() * (lineHeightPx / 18f);
        float outlineOpacity = Math.max(0f,
                Math.min(1f, MusicPlayerConfig.lyricOutlineOpacity()));
        int fboWidth = minecraft.getWindow().getGuiScaledWidth();
        int fboHeight = minecraft.getWindow().getGuiScaledHeight();
        if (effectsReady && outlineWidth > 0.05f && outlineOpacity > 0.01f) {
            // 描边是较亮的边缘：把歌词颜色向白色混合。
            float outlineBrightness = 0.2f;
            int baseRed = (lyricColor >> 16) & 0xFF;
            int baseGreen = (lyricColor >> 8) & 0xFF;
            int baseBlue = lyricColor & 0xFF;
            int outlineRed = Math.round(baseRed + (255 - baseRed) * outlineBrightness);
            int outlineGreen = Math.round(baseGreen + (255 - baseGreen) * outlineBrightness);
            int outlineBlue = Math.round(baseBlue + (255 - baseBlue) * outlineBrightness);
            int outlineRgb = (outlineRed << 16) | (outlineGreen << 8) | outlineBlue;
            int maskSung = 0xFFFFFFFF;
            int maskUnsung = (unsungAlpha << 24) | 0xFFFFFF;
            LyricGlowRenderer.beginSource(fboWidth, fboHeight);
            int rowBase = 0;
            for (int rowIndex = 0; rowIndex < segments.size(); rowIndex++) {
                String row = segments.get(rowIndex);
                float rowLeft = useFragments ? vectorLeft
                        : waterRowLeft(row, vectorLeft, blockWidth, lineHeightPx,
                                vectorLetterSpacing);
                LyricLineRenderer.drawSegmentsMotion(graphics, List.of(row), rowLeft,
                        currentY + rowIndex * lineHeightPx, lineHeightPx,
                        vectorLetterSpacing, LyricEffects.NONE, fullChars,
                        maskSung, maskUnsung, glyphMotion, rowBase, 0f, 0f, 0f);
                rowBase += row.length();
            }
            LyricGlowRenderer.endOutline(graphics, outlineRgb, outlineOpacity,
                    outlineWidth);
        }

        // 外发光是屏幕空间模糊：按精确的 GUI 坐标把行绘制到全屏目标，
        // 再全屏合成模糊结果。不涉及子矩形采样，因此发光不会垂直漂移。
        if (effectsReady) {
            int glowUnsung = (unsungAlpha << 24) | 0xFFFFFF;
            LyricGlowRenderer.begin(fboWidth, fboHeight);
            int rowBase = 0;
            for (int rowIndex = 0; rowIndex < segments.size(); rowIndex++) {
                String row = segments.get(rowIndex);
                float rowLeft = useFragments ? vectorLeft
                        : waterRowLeft(row, vectorLeft, blockWidth, lineHeightPx,
                                vectorLetterSpacing);
                LyricLineRenderer.drawSegmentsMotion(graphics, List.of(row), rowLeft,
                        currentY + rowIndex * lineHeightPx, lineHeightPx,
                        vectorLetterSpacing, LyricEffects.NONE, fullChars,
                        0xFFFFFFFF, glowUnsung, glyphMotion, rowBase, 0f, 0f, 0f);
                rowBase += row.length();
            }
            LyricGlowRenderer.end(graphics, glowColor,
                    Math.round(MusicPlayerConfig.lyricGlowRadius()),
                    MusicPlayerConfig.lyricGlowStrength());
        }

        // 清晰文字画在最上层；内发光来自字形着色器，描边和外发光由
        // LyricGlowRenderer 的全屏通道处理。渐变边界按每个折行分别计算，
        // 因此跨多行的长句不会复用最宽行或总进度。
        float sungPosition = fullChars + sung.currentProgress();
        int rowStart = 0;
        // 即使进入行仍为朴素样式，也始终构建完整的高亮效果，供下一次切换交接。
        LyricEffects highlightBase = currentEffects.withInnerGlow(
                MusicPlayerConfig.lyricInnerGlowOpacity());
        List<LyricEffects> rowEffectList = new java.util.ArrayList<>(
                java.util.Collections.nCopies(segments.size(), highlightBase));
        for (int rowIndex = 0; rowIndex < segments.size(); rowIndex++) {
            String row = segments.get(rowIndex);
            if (row.isEmpty()) {
                continue;
            }
            float rowLeft = useFragments ? vectorLeft
                    : waterRowLeft(row, vectorLeft, blockWidth, lineHeightPx,
                            vectorLetterSpacing);
            LyricEffects rowEffects = highlightBase;
            // 进度边界无论渐变开关与否都需要：开关关闭时用两段颜色按时间扫过。
            float rowWidth = LyricLineRenderer.measureText(
                    row, lineHeightPx, vectorLetterSpacing);
            float charWidth = rowWidth / Math.max(1, row.length());
            float rowBand = Math.max(1f, charWidth
                    * MusicPlayerConfig.lyricGradientWidth());
            float rowBand2 = Math.max(1f, charWidth
                    * MusicPlayerConfig.lyricGradientWidth2());
            boolean completed = sungPosition >= rowStart + row.length();
            float boundary;
            if (completed && rowIndex < segments.size() - 1) {
                // 前一折行已完整唱完：boundary 在行尾之外。
                boundary = gradientOn
                        ? rowLeft + rowWidth + rowBand
                        : rowLeft + rowWidth;
            } else if (completed) {
                // 最后一行完成：boundary 旅行越过行尾。
                if (gradientPassLine != index || gradientPassRow != rowIndex) {
                    gradientPassLine = index;
                    gradientPassRow = rowIndex;
                    gradientPassStartNanos = System.nanoTime();
                    gradientPassDurationMs = gradientPassDurationMs(
                            line, row, rowWidth, rowBand);
                }
                float progress = Math.min(1f,
                        (System.nanoTime() - gradientPassStartNanos)
                                / (gradientPassDurationMs * 1_000_000f));
                float eased = 1f - (1f - progress) * (1f - progress);
                boundary = rowLeft + rowWidth
                        + (gradientOn ? rowBand * eased : 0f);
            } else if (sungPosition <= rowStart) {
                gradientPassLine = -1;
                boundary = gradientOn ? rowLeft - rowBand2 : rowLeft;
            } else {
                gradientPassLine = -1;
                // 精确落在实际字形位置，避免中英文混排（空格较窄）时边界漂移。
                boundary = rowLeft + LyricLineRenderer.boundaryX(
                        row, sungPosition - rowStart, lineHeightPx, vectorLetterSpacing);
            }
            if (gradientOn) {
                rowEffects = highlightBase.withGradient(
                        true, gradientDark, gradientMid, gradientEnd,
                        boundary, rowBand, rowBand2);
            } else {
                rowEffects = highlightBase.withGradient(
                        true, gradientDark, gradientDark, gradientEnd,
                        boundary, 0f, 0f);
            }
            rowEffectList.set(rowIndex, rowEffects);
            if (useFragments) {
                // 正文前不用渐变填充，但保留 3D 碎片的入场 / 退场运动。
                fragmentFillEffects = plainIntro ? currentEffects : rowEffects;
            }
            int localFullChars = Math.max(0,
                    Math.min(row.length(), fullChars - rowStart));
            LyricEffects drawEffects = effectsReady && !plainIntro ? rowEffects : currentEffects;
            LyricLineRenderer.drawSegmentsMotion(graphics, List.of(row), rowLeft,
                    currentY + rowIndex * lineHeightPx, lineHeightPx,
                    vectorLetterSpacing, drawEffects, localFullChars,
                    sungColor, unsungColor, glyphMotion, rowStart,
                    0f, 0f, 0f);
            rowStart += row.length();
        }
        if (useFragments) {
            fragmentRowEffects = plainIntro
                    ? java.util.Collections.nCopies(rowEffectList.size(), currentEffects)
                    : rowEffectList;
        }

        if (useFragments && !currentTranslation.isEmpty()) {
            LyricLineRenderer.drawSegmentsMotion(graphics, currentTranslation, vectorLeft,
                    currentY + segments.size() * scaledLineHeight + 1,
                    translationLineHeight, vectorLetterSpacing, LyricEffects.NONE,
                    Integer.MAX_VALUE, translationColor, translationColor,
                    glyphMotion, text.length(), 0f, 0f, 0f);
        }

        if (useFragments) {
            drawFragmentExitOverflow(graphics);
        } else if (visible > 1 && !singleLineFade) {
            if (waterTransitionSnapshot != null && !plainIntro) {
                drawWaterTransition(graphics, vectorLeft, waterNow, blockWidth);
            }
            if (stackSettled || plainIntro) {
                waterTransitionSnapshot = null;
            }
        }

        if (!useFragments && visible > 1 && !plainIntro) {
            previousWaterSnapshot = new WaterSnapshot(index,
                    List.copyOf(segments), List.copyOf(currentTranslation),
                    scaledLineHeight, translationLineHeight, vectorLetterSpacing,
                    List.copyOf(rowEffectList), sungColor, unsungColor, translationColor,
                    outlineWidth, outlineOpacity,
                    outlineColor(lyricColor),
                    Math.round(MusicPlayerConfig.lyricGlowRadius()),
                    MusicPlayerConfig.lyricGlowStrength(),
                    java.util.Arrays.copyOf(glyphMotion.offsetY, glyphMotion.length()),
                    java.util.Arrays.copyOf(glyphMotion.stretchY, glyphMotion.length()));
        } else {
            previousWaterSnapshot = null;
        }

        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.defaultBlendFunc();
    }


    /** 拉丁字母/数字/撇号/连字符/下划线：不能从单词中间拆开。 */
    private static boolean isWordChar(char c) {
        return c == '\'' || c == '-' || c == '_'
                || (Character.isLetterOrDigit(c) && c < 0x2E80);
    }

    /** 折行限制使用的显示宽度：拉丁/ASCII 为 0.5，CJK 为 1。 */
    private static float wrapUnits(char c) {
        return c < 0x2E80 ? 0.5f : 1f;
    }

    /** 按 {@code maxChars} 把一行歌词拆成多行，并尽量不拆断单词。 */
    private static List<String> wrapLine(String text, int maxChars) {
        List<String> rows = new java.util.ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            // 一个 CJK 字符占 1 单位，一个 ASCII/拉丁字符占 0.5 单位。
            // 因此 maxChars=20 约可容纳 40 个拉丁字符。
            int end = i;
            float units = 0f;
            while (end < text.length()) {
                float next = wrapUnits(text.charAt(end));
                if (units + next > maxChars + 0.0001f) {
                    break;
                }
                units += next;
                end++;
            }
            if (end == i) {
                end = i + 1;
            }
            if (end < text.length()
                    && isWordChar(text.charAt(end - 1))
                    && isWordChar(text.charAt(end))) {
                // 回退到即将被截断的单词开头。
                int wordStart = end - 1;
                while (wordStart > i && isWordChar(text.charAt(wordStart - 1))) {
                    wordStart--;
                }
                if (wordStart > i) {
                    end = wordStart;
                }
            }
            // 如果切分点落在空格上，把空格保留在上一行，让下一行以单词开头而不是
            // 缩进。子串仍然连接成原文，因此字符映射保持不变。
            while (end < text.length() && text.charAt(end) == ' ') {
                end++;
            }
            rows.add(text.substring(i, end));
            i = end;
        }
        return rows;
    }

    private static List<String> lineTranslationRows(QrcLyric.Line line, int maxChars) {
        String translation = LyricManager.translationFor(line.startMs());
        return translation.isEmpty() ? List.of() : wrapLine(translation, maxChars);
    }

    /** 位置编辑预览使用的占位歌词，每行时间戳为 0，因此也会带上歌曲开头的翻译。 */
    private static List<QrcLyric.Line> previewLines(int visible, int maxChars) {
        StringBuilder filler = new StringBuilder();
        while (filler.length() < maxChars) {
            filler.append("示例歌词");
        }
        filler.setLength(maxChars);
        List<QrcLyric.Line> placeholder = new java.util.ArrayList<>(visible);
        for (int i = 0; i < visible; i++) {
            String row = i == (visible - 1) / 2 ? filler.toString() : "歌词上下文示例";
            placeholder.add(new QrcLyric.Line(0L, 0L, row, List.of()));
        }
        return placeholder;
    }

    /**
     * 位置编辑预览的块尺寸：返回 {@code {块宽度, 块顶部相对编辑基准的偏移, 块总高度}}。
     * 水波预设按与正式绘制相同的块布局计算换行和翻译高度；碎片预设只计算当前行。
     */
    public static float[] previewBlockMetrics() {
        boolean fragments = "fragments".equalsIgnoreCase(MusicPlayerConfig.lyricPreset());
        int visible = fragments ? 1 : MusicPlayerConfig.lyricLines();
        int maxChars = MusicPlayerConfig.lyricMaxChars();
        int up = (visible - 1) / 2;
        int index = (visible - 1) / 2;
        int lineHeight = Math.round(Minecraft.getInstance().font.lineHeight
                * MusicPlayerConfig.lyricFontScale());
        int translationHeight = Math.round(Minecraft.getInstance().font.lineHeight
                * MusicPlayerConfig.lyricTranslationScale());
        List<QrcLyric.Line> lines = previewLines(visible, maxChars);
        QrcLyric.Line current = lines.get(index);
        List<String> segments = wrapLine(current.text(), maxChars);
        if (segments.isEmpty()) {
            segments.add(current.text());
        }
        List<String> translation = lineTranslationRows(current, maxChars);
        // 与正式绘制使用同一个与字体无关的容器宽度。
        float blockWidth = maxChars * lineHeight;
        if (fragments) {
            float height = segments.size() * lineHeight;
            if (!translation.isEmpty()) {
                height += translation.size() * translationHeight + 1f;
            }
            return new float[]{blockWidth, 0f, height};
        }
        List<LyricBlockStack.Block> blocks = buildWaterBlocks(lines, index, visible, up,
                segments, translation, maxChars, lineHeight, lineHeight, translationHeight);
        int lineGap = MusicPlayerConfig.lyricLineGap();
        float aboveTotal = 0f;
        float total = 0f;
        for (int i = 0; i < blocks.size(); i++) {
            float height = blocks.get(i).height();
            total += height;
            if (i < up) {
                aboveTotal += height + lineGap;
            }
        }
        total += Math.max(0, blocks.size() - 1) * lineGap;
        float topOffset = up * (lineHeight + lineGap) - aboveTotal;
        return new float[]{blockWidth, topOffset, total};
    }

    /** 构建固定的可见行块窗口，包括首尾占位块。 */
    private static List<LyricBlockStack.Block> buildWaterBlocks(
            List<QrcLyric.Line> lines, int index, int visible, int up,
            List<String> segments, List<String> currentTranslation, int maxChars,
            int contextHeight, int scaledLineHeight, int translationLineHeight) {
        List<LyricBlockStack.Block> blocks = new java.util.ArrayList<>(visible);
        for (int slot = 0; slot < visible; slot++) {
            int lineIndex = index + slot - up;
            if (lineIndex < 0 || lineIndex >= lines.size()) {
                blocks.add(new LyricBlockStack.Block(-1 - slot, List.of(), List.of(),
                        contextHeight, 0f, false, true));
            } else if (lineIndex == index) {
                blocks.add(new LyricBlockStack.Block(index, segments, currentTranslation,
                        scaledLineHeight, translationLineHeight, true, false));
            } else {
                QrcLyric.Line rowLine = lines.get(lineIndex);
                List<String> rows = wrapLine(rowLine.text(), maxChars);
                if (rows.isEmpty()) {
                    rows = List.of(rowLine.text());
                }
                blocks.add(new LyricBlockStack.Block(lineIndex, rows,
                        lineTranslationRows(rowLine, maxChars), contextHeight,
                        translationLineHeight, false, false));
            }
        }
        return blocks;
    }

    private static boolean containsLine(List<LyricBlockStack.Block> blocks, int lineIndex) {
        for (LyricBlockStack.Block block : blocks) {
            if (!block.placeholder() && block.lineIndex() == lineIndex) {
                return true;
            }
        }
        return false;
    }

    /** 上一帧的块矩形（屏幕像素），供位置编辑器使用。 */
    public static int[] blockRect() {
        return new int[]{blockLeft, blockTop, blockRight, blockBottom};
    }

    /**
     * 推进逐字符弹簧状态。水波按阅读顺序（含换行）对每个字符只触发一次；
     * ASCII 半角字符的启动间隔是全角字符的一半；已唱到的字符使用独立的提升弹簧上移并保持。
     */
    private static float[] updateMotion(int lineIndex, String text, int fullChars,
                                        float textScale) {
        long now = System.nanoTime();
        int length = text.length();
        if (length <= 0) {
            motionLineIndex = lineIndex;
            return new float[0];
        }
        if (lineIndex != motionLineIndex || motionOffsets == null
                || motionOffsets.length != length) {
            motionLineIndex = lineIndex;
            motionStartNanos = now;
            motionLastNanos = now;
            motionWavePos = new float[length];
            java.util.Arrays.fill(motionWavePos, WAVE_REST_PX);
            motionWaveVel = new float[length];
            motionLiftPos = new float[length];
            motionLiftVel = new float[length];
            motionOffsets = new float[length];
            motionStretch = new float[length];
            motionKicked = new boolean[length];
            return motionOffsets;
        }

        float dt = Math.min(0.05f, (now - motionLastNanos) / 1_000_000_000f);
        if (dt <= 0f) {
            return motionOffsets;
        }
        motionLastNanos = now;
        float elapsed = (now - motionStartNanos) / 1_000_000_000f;

        float kickAt = 0f;
        for (int i = 0; i < length; i++) {
            if (i > 0) {
                // 半角字符（ASCII）只占半个显示宽度，启动间隔也减半，
                // 避免英文等半角歌词因为字符数量多导致整句水波拖得太长。
                kickAt += text.charAt(i) <= 0x7F
                        ? WAVE_HALF_CHAR_DELAY_SEC
                        : WAVE_DELAY_SEC;
            }
            if (!motionKicked[i] && elapsed >= kickAt) {
                motionKicked[i] = true;
                motionWaveVel[i] += WAVE_IMPULSE;
            }
            float waveTarget = motionKicked[i] ? WAVE_REST_PX : 0f;
            updateSpring(motionWavePos, motionWaveVel, i, waveTarget,
                    WAVE_STIFFNESS, WAVE_DAMPING, dt);
            // 字符一旦进入已唱范围就抬升到 LIFT_PX 并保持，不再回落到水波静止位置。
            float liftTarget = i <= fullChars ? LIFT_PX : 0f;
            updateSpring(motionLiftPos, motionLiftVel, i, liftTarget,
                    LIFT_STIFFNESS, LIFT_DAMPING, dt);
            float waveDelta = motionWavePos[i] - WAVE_REST_PX;
            float motionScale = Math.max(0.25f, textScale);
            motionOffsets[i] = motionLiftPos[i];
            // WAVE_REST_PX 是弹簧的静止位置，不是形变：先减去它，让稳定后的字形恢复到
            // 原始高度。渲染器以字形底边为固定点应用这个垂直形变：只保留向下压缩，
            // 弹簧的向上阶段不产生任何形变。
            motionStretch[i] = waveDelta > 0f
                    ? -waveDelta * WAVE_DOWN_STRETCH_FACTOR * motionScale
                    : 0f;
        }
        return motionOffsets;
    }

    /** 切歌时清除所有逐行动画/快照状态。 */
    private static void resetLineTransition() {
        animatedIndex = -1;
        switchAtNanos = 0L;
        WATER_STACK.reset();
        leavingTop = null;
        previousTopRow = null;
        fadingTopRow = null;
        previousWaterSnapshot = null;
        waterTransitionSnapshot = null;
        waterTransitionStartNanos = 0L;
        RETIRED_WATER_MOTIONS.clear();
        singleFadeLine = -1;
        singleFadeStartNanos = 0L;
        motionLineIndex = -1;
        motionOffsets = null;
        motionStretch = null;
        motionWavePos = null;
        motionWaveVel = null;
        motionLiftPos = null;
        motionLiftVel = null;
        motionKicked = null;
        fadeLineIndex = -1;
        fadeOutStartNanos = 0L;
        fragmentLineIndex = -1;
        fragmentMotion = null;
        fragmentPreset = null;
        fragmentExits.clear();
        gradientPassLine = -1;
        gradientPassRow = -1;
    }

    private static int withAlpha(int color, float factor) {
        int alpha = Math.round(((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, factor)));
        return (alpha << 24) | (color & 0xFFFFFF);
    }

    private static void rememberRetiredWaterMotion(WaterSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        RETIRED_WATER_MOTIONS.put(snapshot.lineIndex(),
                new RetiredWaterMotion(snapshot.offsetY(), snapshot.stretchY()));
    }

    private static LyricGlyphMotion retiredWaterMotion(int lineIndex, int currentLineIndex) {
        if (lineIndex >= currentLineIndex) {
            return null;
        }
        RetiredWaterMotion retired = RETIRED_WATER_MOTIONS.get(lineIndex);
        if (retired == null || retired.offsetY() == null || retired.offsetY().length == 0) {
            return null;
        }
        LyricGlyphMotion motion = new LyricGlyphMotion(retired.offsetY().length);
        System.arraycopy(retired.offsetY(), 0, motion.offsetY, 0, retired.offsetY().length);
        if (retired.stretchY() != null) {
            System.arraycopy(retired.stretchY(), 0, motion.stretchY, 0,
                    Math.min(retired.stretchY().length, motion.length()));
        }
        return motion;
    }

    /** 水波预设按配置把一行文字对齐到块宽度内。 */
    private static float waterRowLeft(String row, float blockLeft, float blockWidth,
                                      float lineHeight, float spacing) {
        String alignment = MusicPlayerConfig.lyricAlignment();
        if ("left".equals(alignment) || row.isEmpty()) {
            return blockLeft;
        }
        float rowWidth = LyricLineRenderer.measureText(row, lineHeight, spacing);
        float offset = Math.max(0f, blockWidth - rowWidth);
        if ("center".equals(alignment)) {
            return blockLeft + offset * 0.5f;
        }
        return blockLeft + offset;
    }

    /** 在指定顶部位置绘制非当前块（正文 + 翻译）。 */
    private static void drawContextBlock(GuiGraphics graphics, LyricBlockStack.Block block,
                                         float y, float leftX, int color,
                                         int translationColor, int currentLineIndex,
                                         float blockWidth) {
        if (block == null || block.placeholder() || block.text().isEmpty()) {
            return;
        }
        LyricGlyphMotion motion = retiredWaterMotion(block.lineIndex(), currentLineIndex);
        int charBase = 0;
        for (int row = 0; row < block.text().size(); row++) {
            String rowText = block.text().get(row);
            float rowLeft = waterRowLeft(rowText, leftX, blockWidth,
                    block.textHeight(), 0f);
            LyricLineRenderer.drawSegmentsMotion(graphics, List.of(rowText), rowLeft,
                    y + row * block.textHeight(), block.textHeight(), 0f,
                    LyricEffects.NONE, Integer.MAX_VALUE, color, color,
                    motion, charBase, 0f, 0f, 0f);
            charBase += rowText.length();
        }
        if (!block.translation().isEmpty()) {
            for (int row = 0; row < block.translation().size(); row++) {
                String rowText = block.translation().get(row);
                float rowLeft = waterRowLeft(rowText, leftX, blockWidth,
                        block.translationHeight(), 0f);
                LyricLineRenderer.drawSegments(graphics, List.of(rowText), rowLeft,
                        y + block.translationTop() + row * block.translationHeight(),
                        block.translationHeight(), 0f, LyricEffects.NONE,
                        Integer.MAX_VALUE, translationColor, translationColor);
            }
        }
    }

    /** 退场水波快照使用的描边颜色（基于底色稍微提亮）。 */
    private static int outlineColor(int baseRgb) {
        int red = (baseRgb >> 16) & 0xFF;
        int green = (baseRgb >> 8) & 0xFF;
        int blue = baseRgb & 0xFF;
        return (Math.round(red + (255 - red) * 0.2f) << 16)
                | (Math.round(green + (255 - green) * 0.2f) << 8)
                | Math.round(blue + (255 - blue) * 0.2f);
    }

    /**
     * 旧当前行移动到上下文槽位时绘制它。它会保留当前字号、渐变、描边和发光，
     * 直到块栈稳定。
     */
    private static void drawWaterTransition(GuiGraphics graphics, float leftX, long now,
                                            float blockWidth) {
        WaterSnapshot snap = waterTransitionSnapshot;
        if (snap == null) {
            return;
        }
        int slot = WATER_STACK.slotOfLine(snap.lineIndex());
        if (slot < 0) {
            waterTransitionSnapshot = null;
            return;
        }
        float y = WATER_STACK.top(slot);
        // 保留切句前逐字符的上移/拉伸姿态。否则旧当前行变成上下文快照时，
        // 已唱字符的 LIFT_PX（1px）会丢失，上移刚开始时看起来先落回原位。
        LyricGlyphMotion motion = null;
        float[] offsetY = snap.offsetY();
        if (offsetY != null && offsetY.length > 0) {
            motion = new LyricGlyphMotion(offsetY.length);
            System.arraycopy(offsetY, 0, motion.offsetY, 0, offsetY.length);
            float[] stretchY = snap.stretchY();
            if (stretchY != null) {
                System.arraycopy(stretchY, 0, motion.stretchY, 0,
                        Math.min(stretchY.length, motion.length()));
            }
        }
        if (snap.glowStrength() > 0.01f) {
            int width = Minecraft.getInstance().getWindow().getGuiScaledWidth();
            int height = Minecraft.getInstance().getWindow().getGuiScaledHeight();
            LyricGlowRenderer.begin(width, height);
            int charBase = 0;
            for (int row = 0; row < snap.text().size(); row++) {
                String rowText = snap.text().get(row);
                float rowLeft = waterRowLeft(rowText, leftX, blockWidth,
                        snap.lineHeight(), snap.spacing());
                LyricLineRenderer.drawSegmentsMotion(graphics,
                        List.of(rowText), rowLeft,
                        y + row * snap.lineHeight(), snap.lineHeight(),
                        snap.spacing(), LyricEffects.NONE, Integer.MAX_VALUE,
                        0xFFFFFFFF, 0xFFFFFFFF, motion, charBase, 0f, 0f, 0f);
                charBase += rowText.length();
            }
            LyricGlowRenderer.end(graphics, snap.sungColor() & 0xFFFFFF,
                    Math.round(snap.glowRadius()), snap.glowStrength());
        }
        if (snap.outlineWidth() > 0.05f && snap.outlineOpacity() > 0.01f) {
            int width = Minecraft.getInstance().getWindow().getGuiScaledWidth();
            int height = Minecraft.getInstance().getWindow().getGuiScaledHeight();
            LyricGlowRenderer.beginSource(width, height);
            int charBase = 0;
            for (int row = 0; row < snap.text().size(); row++) {
                String rowText = snap.text().get(row);
                float rowLeft = waterRowLeft(rowText, leftX, blockWidth,
                        snap.lineHeight(), snap.spacing());
                LyricLineRenderer.drawSegmentsMotion(graphics,
                        List.of(rowText), rowLeft,
                        y + row * snap.lineHeight(), snap.lineHeight(),
                        snap.spacing(), LyricEffects.NONE, Integer.MAX_VALUE,
                        0xFFFFFFFF, 0xFFFFFFFF, motion, charBase, 0f, 0f, 0f);
                charBase += rowText.length();
            }
            LyricGlowRenderer.endOutline(graphics, snap.outlineColor(),
                    snap.outlineOpacity(), snap.outlineWidth());
        }
        float elapsed = Math.max(0f,
                (now - waterTransitionStartNanos) / 1_000_000_000f);
        float progress = Math.min(1f, elapsed / WATER_TRANSITION_SEC);
        float eased = 1f - (1f - progress) * (1f - progress);
        int charBase = 0;
        for (int row = 0; row < snap.text().size(); row++) {
            String rowText = snap.text().get(row);
            LyricEffects effect = row < snap.effects().size()
                    ? snap.effects().get(row) : LyricEffects.NONE;
            if (effect.gradient()) {
                effect = effect.shiftGradient(eased * effect.gradientBand());
            }
            float rowLeft = waterRowLeft(rowText, leftX, blockWidth,
                    snap.lineHeight(), snap.spacing());
            LyricLineRenderer.drawSegmentsMotion(graphics,
                    List.of(rowText), rowLeft,
                    y + row * snap.lineHeight(), snap.lineHeight(), snap.spacing(),
                    effect, Integer.MAX_VALUE, snap.sungColor(), snap.unsungColor(),
                    motion, charBase, 0f, 0f, 0f);
            charBase += rowText.length();
        }
        if (!snap.translation().isEmpty()) {
            float translationY = y + snap.text().size() * snap.lineHeight() + 1;
            for (String rowText : snap.translation()) {
                float rowLeft = waterRowLeft(rowText, leftX, blockWidth,
                        snap.translationHeight(), snap.spacing());
                LyricLineRenderer.drawSegments(graphics, List.of(rowText), rowLeft,
                        translationY, snap.translationHeight(), snap.spacing(),
                        LyricEffects.NONE, Integer.MAX_VALUE,
                        snap.translationColor(), snap.translationColor());
                translationY += snap.translationHeight();
            }
        }
    }

    private static void drawStationarySnapshot(GuiGraphics graphics, RowSnapshot row,
                                               float alpha, float leftX, float blockWidth) {
        if (row == null || alpha <= 0.01f) {
            return;
        }
        int color = withAlpha(row.color(), alpha);
        for (int index = 0; index < row.segments().size(); index++) {
            String rowText = row.segments().get(index);
            float rowLeft = waterRowLeft(rowText, leftX, blockWidth,
                    row.lineHeight(), 0f);
            LyricLineRenderer.drawSegments(graphics, List.of(rowText), rowLeft,
                    row.y() + index * row.lineHeight(), row.lineHeight(),
                    0f, LyricEffects.NONE, Integer.MAX_VALUE, color, color);
        }
        if (!row.translation().isEmpty()) {
            float translationY = row.y() + row.segments().size() * row.lineHeight() + 1;
            for (String rowText : row.translation()) {
                float rowLeft = waterRowLeft(rowText, leftX, blockWidth,
                        row.translationHeight(), 0f);
                LyricLineRenderer.drawSegments(graphics, List.of(rowText), rowLeft,
                        translationY, row.translationHeight(), 0f, LyricEffects.NONE,
                        Integer.MAX_VALUE, color, color);
                translationY += row.translationHeight();
            }
        }
    }

    /**
     * 正文前预览时每一行的显示时长：按该行总时长做非线性压缩。
     * 2 秒的参考行是 4 倍速，越长的行加速越多，越短的行加速越少，但始终大于 1 倍速。
     */
    private static long nonBodyPreviewDurationMs(List<QrcLyric.Line> lines, int index) {
        QrcLyric.Line line = lines.get(index);
        long originalMs = line.durationMs();
        if (originalMs <= 0L && index + 1 < lines.size()) {
            originalMs = lines.get(index + 1).startMs() - line.startMs();
        }
        if (originalMs <= 0L) {
            originalMs = Math.max(500L, line.text().length() * 150L);
        }
        double seconds = originalMs / 1000.0;
        double speed = 1.0 + (NON_BODY_REFERENCE_SPEED - 1.0)
                * Math.sqrt(seconds / NON_BODY_REFERENCE_SECONDS);
        long previewMs = (long) Math.ceil(originalMs / speed);
        return Math.max(1L, previewMs);
    }

    private static float updateLineAlpha(int lineIndex, int length, int fullChars) {
        long now = System.nanoTime();
        if (fadeLineIndex != lineIndex) {
            fadeLineIndex = lineIndex;
            fadeInStartNanos = now;
            fadeOutStartNanos = 0L;
        }
        float fadeIn = Math.min(1f,
                (now - fadeInStartNanos) / (FADE_IN_SEC * 1_000_000_000f));
        if (length > 0 && fullChars >= length) {
            if (fadeOutStartNanos == 0L) {
                fadeOutStartNanos = now;
            }
            float fadeOut = 1f - Math.min(1f,
                    (now - fadeOutStartNanos) / (FADE_OUT_SEC * 1_000_000_000f));
            return Math.max(0f, Math.min(fadeIn, fadeOut));
        }
        fadeOutStartNanos = 0L;
        return fadeIn;
    }

    private static LyricGlyphMotion updateFragments(int lineIndex, int length,
                                                     int fullChars,
                                                     List<String> segments,
                                                     List<String> translationRows,
                                                     float leftX, float topY,
                                                     float lineHeight, float spacing,
                                                     float translationTop,
                                                     float translationLineHeight) {
        long now = System.nanoTime();
        int translationLength = 0;
        for (String row : translationRows) {
            translationLength += row.length();
        }
        int total = length + translationLength;
        boolean reset = fragmentLineIndex != lineIndex
                || fragmentMotion == null
                || fragmentMotion.length() != total
                || !"fragments".equals(fragmentPreset);
        if (reset) {
            if (fragmentMotion != null && fragmentLineIndex >= 0) {
                createFragmentExit(fragmentExitTopY, fragmentExitLeftX,
                        fragmentExitTranslationTop);
            }
            fragmentLineIndex = lineIndex;
            fragmentLastNanos = now;
            fragmentStartNanos = now;
            fragmentPreset = "fragments";
            fragmentTextLength = length;
            fragmentSegments = List.copyOf(segments);
            fragmentTranslationRows = List.copyOf(translationRows);
            fragmentTopY = topY;
            fragmentLeftX = leftX;
            fragmentLineHeight = lineHeight;
            fragmentSpacing = spacing;
            fragmentTranslationTop = translationTop;
            fragmentTranslationHeight = translationLineHeight;
            initFragmentEntry(total);
            return fragmentMotion;
        }

        float dt = Math.min(0.05f, (now - fragmentLastNanos) / 1_000_000_000f);
        if (dt <= 0f) {
            return fragmentMotion;
        }
        fragmentLastNanos = now;
        float elapsed = (now - fragmentStartNanos) / 1_000_000_000f;
        for (int i = 0; i < total; i++) {
            int delayIndex = i < fragmentTextLength
                    ? i : i - fragmentTextLength;
            float local = elapsed - delayIndex * FRAGMENT_ENTRY_STAGGER_SEC;
            if (local < 0f) {
                fragmentMotion.charAlpha[i] = 0f;
                continue;
            }
            float entryAlpha = Math.min(1f, local / FADE_IN_SEC);
            boolean assembled = local * 1000f >= FRAGMENT_ENTRY_MS;
            float targetX = 0f;
            float targetY = 0f;
            float targetZ = 0f;
            float targetScale = 1f;
            if (assembled) {
                if (now >= fragmentNextIdle[i]) {
                    fragmentIdleX[i] = randomRange(-FRAGMENT_IDLE_X, FRAGMENT_IDLE_X);
                    fragmentIdleY[i] = randomRange(-FRAGMENT_IDLE_Y, FRAGMENT_IDLE_Y);
                    fragmentIdleZ[i] = randomRange(-FRAGMENT_IDLE_Z, FRAGMENT_IDLE_Z);
                    fragmentIdleScale[i] = 1f
                            + randomRange(-FRAGMENT_IDLE_SCALE, FRAGMENT_IDLE_SCALE);
                    fragmentNextIdle[i] = now + (long) randomRange(
                            FRAGMENT_IDLE_MIN_MS, FRAGMENT_IDLE_MAX_MS) * 1_000_000L;
                }
                targetX = fragmentIdleX[i];
                targetY = fragmentIdleY[i];
                targetZ = fragmentIdleZ[i];
                targetScale = fragmentIdleScale[i];
            }
            float stiffness = assembled ? FRAGMENT_IDLE_STIFFNESS : FRAGMENT_STIFFNESS;
            float damping = assembled ? FRAGMENT_IDLE_DAMPING : FRAGMENT_DAMPING;
            updateSpring(fragmentMotion.offsetX, fragmentVelX, i, targetX,
                    stiffness, damping, dt);
            updateSpring(fragmentMotion.offsetY, fragmentVelY, i, targetY,
                    stiffness, damping, dt);
            updateSpring(fragmentMotion.offsetZ, fragmentVelZ, i, targetZ,
                    stiffness, damping, dt);
            // 入场期间保持随机角度，随后弹回竖直。
            updateSpring(fragmentMotion.rotX, fragmentVelRotX, i,
                    assembled ? 0f : fragmentEntryRotX[i],
                    FRAGMENT_STIFFNESS, FRAGMENT_DAMPING, dt);
            updateSpring(fragmentMotion.rotY, fragmentVelRotY, i,
                    assembled ? 0f : fragmentEntryRotY[i],
                    FRAGMENT_STIFFNESS, FRAGMENT_DAMPING, dt);
            updateSpring(fragmentMotion.rotZ, fragmentVelRotZ, i,
                    assembled ? 0f : fragmentEntryRotZ[i],
                    FRAGMENT_STIFFNESS, FRAGMENT_DAMPING, dt);
            updateSpring(fragmentMotion.scale, fragmentVelScale, i, targetScale,
                    FRAGMENT_SCALE_STIFFNESS, FRAGMENT_IDLE_DAMPING, dt);
            fragmentMotion.charAlpha[i] = entryAlpha;
            if (assembled) {
                // 硬边界把随机待机运动限制在配置范围内。
                fragmentMotion.offsetX[i] = clamp(fragmentMotion.offsetX[i],
                        -FRAGMENT_IDLE_X, FRAGMENT_IDLE_X);
                fragmentMotion.offsetY[i] = clamp(fragmentMotion.offsetY[i],
                        -FRAGMENT_IDLE_Y, FRAGMENT_IDLE_Y);
                fragmentMotion.offsetZ[i] = clamp(fragmentMotion.offsetZ[i],
                        -FRAGMENT_IDLE_Z, FRAGMENT_IDLE_Z);
                fragmentMotion.scale[i] = clamp(fragmentMotion.scale[i],
                        1f - FRAGMENT_IDLE_SCALE, 1f + FRAGMENT_IDLE_SCALE);
            }
        }
        fragmentMotion.alpha = 1f;
        return fragmentMotion;
    }

    private static void initFragmentEntry(int total) {
        fragmentMotion = new LyricGlyphMotion(total);
        fragmentVelX = new float[total];
        fragmentVelY = new float[total];
        fragmentVelZ = new float[total];
        fragmentVelRotX = new float[total];
        fragmentVelRotY = new float[total];
        fragmentVelRotZ = new float[total];
        fragmentVelScale = new float[total];
        fragmentIdleX = new float[total];
        fragmentIdleY = new float[total];
        fragmentIdleZ = new float[total];
        fragmentIdleScale = new float[total];
        fragmentEntryRotX = new float[total];
        fragmentEntryRotY = new float[total];
        fragmentEntryRotZ = new float[total];
        fragmentNextIdle = new long[total];
        for (int i = 0; i < total; i++) {
            fragmentMotion.offsetX[i] = randomRange(
                    -FRAGMENT_SCATTER_X, FRAGMENT_SCATTER_X);
            fragmentMotion.offsetY[i] = randomRange(
                    -FRAGMENT_SCATTER_Y, FRAGMENT_SCATTER_Y);
            fragmentMotion.offsetZ[i] = -10f
                    - fragmentRandom.nextFloat() * FRAGMENT_SCATTER_Z;
            fragmentEntryRotX[i] = randomRange(
                    -FRAGMENT_ENTRY_ROTATION, FRAGMENT_ENTRY_ROTATION);
            fragmentEntryRotY[i] = randomRange(
                    -FRAGMENT_ENTRY_ROTATION, FRAGMENT_ENTRY_ROTATION);
            fragmentEntryRotZ[i] = randomRange(
                    -FRAGMENT_ENTRY_ROTATION, FRAGMENT_ENTRY_ROTATION);
            fragmentMotion.rotX[i] = fragmentEntryRotX[i];
            fragmentMotion.rotY[i] = fragmentEntryRotY[i];
            fragmentMotion.rotZ[i] = fragmentEntryRotZ[i];
            fragmentMotion.scale[i] = randomRange(0.65f, 1.15f);
            fragmentIdleScale[i] = 1f;
            fragmentMotion.charAlpha[i] = 0f;
            int delayIndex = i < fragmentTextLength
                    ? i : i - fragmentTextLength;
            fragmentNextIdle[i] = fragmentStartNanos
                    + (long) (delayIndex * FRAGMENT_ENTRY_STAGGER_SEC * 1000f
                    + FRAGMENT_ENTRY_MS + randomRange(
                    FRAGMENT_IDLE_MIN_MS, FRAGMENT_IDLE_MAX_MS)) * 1_000_000L;
        }
        fragmentMotion.alpha = 1f;
    }

    private static void createFragmentExit(float top, float left, float translationTop) {
        if (fragmentMotion == null || fragmentMotion.length() == 0) {
            return;
        }
        FragmentExit exit = new FragmentExit();
        // 从当前显示的行位置开始；目标是相对当前逐字符偏移的，
        // 因此散开过程保持连续。
        exit.motion = copyMotion(fragmentMotion);
        exit.motion.alpha = 1f;
        exit.text = fragmentSegments;
        exit.translation = fragmentTranslationRows;
        exit.textLength = fragmentTextLength;
        exit.top = top;
        exit.lineHeight = fragmentLineHeight;
        exit.spacing = fragmentSpacing;
        // 翻译跟随退场行的实际折行数。
        exit.translationTop = top + exit.text.size() * exit.lineHeight + 1;
        exit.translationHeight = fragmentTranslationHeight;
        exit.color = fragmentColor;
        exit.effects = fragmentFillEffects;
        exit.rowEffects = fragmentRowEffects.isEmpty()
                ? java.util.Collections.nCopies(exit.text.size(), fragmentFillEffects)
                : fragmentRowEffects;
        exit.sungColor = fragmentSungSnapshot;
        exit.unsungColor = fragmentUnsungSnapshot;
        exit.translationColor = fragmentTranslationSnapshot;
        exit.glowColor = fragmentGlowColor;
        exit.glowRadius = fragmentGlowRadius;
        exit.glowStrength = fragmentGlowStrength;
        exit.outlineWidth = fragmentOutlineWidth;
        exit.outlineOpacity = fragmentOutlineOpacity;
        exit.startNanos = System.nanoTime();
        exit.lastNanos = exit.startNanos;
        exit.gradientProgress = 0f;
        // 让渐变在整个退场过程中持续移动，否则会在字符尚未完全离开时就到达终态颜色，
        // 看起来像冻住了。以歌词推导的结束速度的两倍继续（时长减半）。
        exit.gradientPassMs = Math.max(50f, gradientPassDurationMs * 0.5f);
        exit.leftX = left;
        int n = exit.motion.length();
        int textLength = Math.min(n, fragmentTextLength);
        exit.active = new boolean[n];
        exit.delayIndex = new int[n];
        exit.baseAlpha = new float[n];
        exit.idleX = new float[n];
        exit.idleY = new float[n];
        exit.idleZ = new float[n];
        exit.idleScale = new float[n];
        exit.nextIdle = new long[n];
        exit.vx = new float[n];
        exit.vy = new float[n];
        exit.vz = new float[n];
        exit.vrx = new float[n];
        exit.vry = new float[n];
        exit.vrz = new float[n];
        exit.vs = new float[n];
        exit.tx = new float[n];
        exit.ty = new float[n];
        exit.tz = new float[n];
        exit.trx = new float[n];
        exit.try_ = new float[n];
        exit.trz = new float[n];
        exit.ts = new float[n];
        int textActive = 0;
        int translationActive = 0;
        int maxTextDelay = -1;
        int maxTranslationDelay = -1;
        for (int i = 0; i < n; i++) {
            exit.baseAlpha[i] = exit.motion.charAlpha[i];
            exit.active[i] = exit.baseAlpha[i] > 0.01f;
            if (exit.active[i]) {
                if (i < textLength) {
                    exit.delayIndex[i] = textActive;
                    maxTextDelay = Math.max(maxTextDelay, textActive);
                    textActive++;
                } else {
                    exit.delayIndex[i] = translationActive;
                    maxTranslationDelay = Math.max(maxTranslationDelay, translationActive);
                    translationActive++;
                }
            } else {
                exit.motion.charAlpha[i] = 0f;
            }
            if (i < fragmentIdleX.length) {
                exit.idleX[i] = fragmentIdleX[i];
                exit.idleY[i] = fragmentIdleY[i];
                exit.idleZ[i] = fragmentIdleZ[i];
                exit.idleScale[i] = fragmentIdleScale[i];
                exit.nextIdle[i] = fragmentNextIdle[i];
            } else {
                exit.idleScale[i] = 1f;
                exit.nextIdle[i] = exit.startNanos;
            }
            if (i < fragmentVelX.length) {
                exit.vx[i] = fragmentVelX[i];
                exit.vy[i] = fragmentVelY[i];
                exit.vz[i] = fragmentVelZ[i];
                exit.vrx[i] = fragmentVelRotX[i];
                exit.vry[i] = fragmentVelRotY[i];
                exit.vrz[i] = fragmentVelRotZ[i];
                exit.vs[i] = fragmentVelScale[i];
            }
            exit.tx[i] = exit.motion.offsetX[i] + randomRange(-80f, 80f);
            exit.ty[i] = exit.motion.offsetY[i] + randomRange(-60f, 60f);
            exit.tz[i] = exit.motion.offsetZ[i]
                    - 90f - fragmentRandom.nextFloat() * 220f;
            exit.trx[i] = exit.motion.rotX[i] + randomRange(-80f, 80f);
            exit.try_[i] = exit.motion.rotY[i] + randomRange(-80f, 80f);
            exit.trz[i] = exit.motion.rotZ[i] + randomRange(-80f, 80f);
            exit.ts[i] = randomRange(0.35f, 1.0f);
        }
        int maxDelay = Math.max(Math.max(0, maxTextDelay),
                Math.max(0, maxTranslationDelay));
        exit.lifetimeSec = FRAGMENT_EXIT_MS / 1000f
                + maxDelay * FRAGMENT_EXIT_STAGGER_SEC;
        if (textActive == 0 && translationActive == 0) {
            return;
        }
        fragmentExits.add(exit);
    }

    private static void updateFragmentExits() {
        long now = System.nanoTime();
        java.util.Iterator<FragmentExit> iterator = fragmentExits.iterator();
        while (iterator.hasNext()) {
            FragmentExit exit = iterator.next();
            float elapsed = (now - exit.startNanos) / 1_000_000_000f;
            if (elapsed >= exit.lifetimeSec) {
                iterator.remove();
                continue;
            }
            exit.motion.alpha = 1f;
            float gradientT = Math.min(1f,
                    elapsed * 1000f / Math.max(50f, exit.gradientPassMs));
            exit.gradientProgress = 1f - (1f - gradientT) * (1f - gradientT);
            float fadeSec = Math.max(0.05f, FRAGMENT_EXIT_MS / 1000f);
            int n = exit.motion.length();
            float dt = Math.min(0.05f,
                    (now - exit.lastNanos) / 1_000_000_000f);
            exit.lastNanos = now;
            if (dt <= 0f) {
                continue;
            }
            for (int i = 0; i < n; i++) {
                if (!exit.active[i]) {
                    exit.motion.charAlpha[i] = 0f;
                    continue;
                }
                float local = elapsed
                        - exit.delayIndex[i] * FRAGMENT_EXIT_STAGGER_SEC;
                if (local <= 0f) {
                    // 尚未开始散开：保持待机动画，不要冻结。
                    exit.motion.charAlpha[i] = exit.baseAlpha[i];
                    if (now >= exit.nextIdle[i]) {
                        exit.idleX[i] = randomRange(-FRAGMENT_IDLE_X, FRAGMENT_IDLE_X);
                        exit.idleY[i] = randomRange(-FRAGMENT_IDLE_Y, FRAGMENT_IDLE_Y);
                        exit.idleZ[i] = randomRange(-FRAGMENT_IDLE_Z, FRAGMENT_IDLE_Z);
                        exit.idleScale[i] = 1f
                                + randomRange(-FRAGMENT_IDLE_SCALE, FRAGMENT_IDLE_SCALE);
                        exit.nextIdle[i] = now + (long) randomRange(
                                FRAGMENT_IDLE_MIN_MS, FRAGMENT_IDLE_MAX_MS) * 1_000_000L;
                    }
                    updateSpring(exit.motion.offsetX, exit.vx, i, exit.idleX[i],
                            FRAGMENT_IDLE_STIFFNESS, FRAGMENT_IDLE_DAMPING, dt);
                    updateSpring(exit.motion.offsetY, exit.vy, i, exit.idleY[i],
                            FRAGMENT_IDLE_STIFFNESS, FRAGMENT_IDLE_DAMPING, dt);
                    updateSpring(exit.motion.offsetZ, exit.vz, i, exit.idleZ[i],
                            FRAGMENT_IDLE_STIFFNESS, FRAGMENT_IDLE_DAMPING, dt);
                    updateSpring(exit.motion.scale, exit.vs, i, exit.idleScale[i],
                            FRAGMENT_SCALE_STIFFNESS, FRAGMENT_IDLE_DAMPING, dt);
                    continue;
                }
                exit.motion.charAlpha[i] = exit.baseAlpha[i]
                        * Math.max(0f, Math.min(1f, 1f - local / fadeSec));
                float charDt = Math.min(dt, local);
                updateSpring(exit.motion.offsetX, exit.vx, i, exit.tx[i],
                        FRAGMENT_EXIT_STIFFNESS, FRAGMENT_EXIT_DAMPING, charDt);
                updateSpring(exit.motion.offsetY, exit.vy, i, exit.ty[i],
                        FRAGMENT_EXIT_STIFFNESS, FRAGMENT_EXIT_DAMPING, charDt);
                updateSpring(exit.motion.offsetZ, exit.vz, i, exit.tz[i],
                        FRAGMENT_EXIT_STIFFNESS, FRAGMENT_EXIT_DAMPING, charDt);
                updateSpring(exit.motion.rotX, exit.vrx, i, exit.trx[i],
                        FRAGMENT_EXIT_STIFFNESS, FRAGMENT_EXIT_DAMPING, charDt);
                updateSpring(exit.motion.rotY, exit.vry, i, exit.try_[i],
                        FRAGMENT_EXIT_STIFFNESS, FRAGMENT_EXIT_DAMPING, charDt);
                updateSpring(exit.motion.rotZ, exit.vrz, i, exit.trz[i],
                        FRAGMENT_EXIT_STIFFNESS, FRAGMENT_EXIT_DAMPING, charDt);
                updateSpring(exit.motion.scale, exit.vs, i, exit.ts[i],
                        FRAGMENT_SCALE_STIFFNESS, FRAGMENT_EXIT_DAMPING, charDt);
            }
        }
    }

    private static void drawFragmentExits(GuiGraphics graphics) {
        if (fragmentExits.isEmpty()) {
            return;
        }
        FragmentExit first = fragmentExits.get(0);
        if (first.glowStrength > 0.01f) {
            int width = Minecraft.getInstance().getWindow().getGuiScaledWidth();
            int height = Minecraft.getInstance().getWindow().getGuiScaledHeight();
            LyricGlowRenderer.begin(width, height);
            for (FragmentExit exit : fragmentExits) {
                if (exit.text.isEmpty()) {
                    continue;
                }
                LyricLineRenderer.drawSegmentsMotion(graphics,
                        List.of(exit.text.get(0)), exit.leftX,
                        exit.top, exit.lineHeight, exit.spacing, LyricEffects.NONE,
                        Integer.MAX_VALUE, 0xFFFFFFFF, 0xFFFFFFFF, exit.motion,
                        0, 0f, 0f, 0f);
            }
            LyricGlowRenderer.end(graphics, first.glowColor,
                    Math.round(first.glowRadius), first.glowStrength);
        }

        for (FragmentExit exit : fragmentExits) {
            int base = 0xFF000000 | exit.color;
            if (!exit.text.isEmpty()
                    && exit.outlineWidth > 0.05f && exit.outlineOpacity > 0.01f) {
                int red = exit.color >> 16 & 0xFF;
                int green = exit.color >> 8 & 0xFF;
                int blue = exit.color & 0xFF;
                int outlineRgb = (Math.round(red + (255 - red) * 0.2f) << 16)
                        | (Math.round(green + (255 - green) * 0.2f) << 8)
                        | Math.round(blue + (255 - blue) * 0.2f);
                int width = Minecraft.getInstance().getWindow().getGuiScaledWidth();
                int height = Minecraft.getInstance().getWindow().getGuiScaledHeight();
                LyricGlowRenderer.beginSource(width, height);
                LyricLineRenderer.drawSegmentsMotion(graphics,
                        List.of(exit.text.get(0)), exit.leftX, exit.top,
                        exit.lineHeight, exit.spacing, LyricEffects.NONE,
                        Integer.MAX_VALUE, 0xFFFFFFFF, 0xFFFFFFFF, exit.motion,
                        0, 0f, 0f, 0f);
                LyricGlowRenderer.endOutline(graphics, outlineRgb,
                        exit.outlineOpacity, exit.outlineWidth);
            }

            if (!exit.text.isEmpty()) {
                LyricLineRenderer.drawSegmentsMotion(graphics,
                        List.of(exit.text.get(0)), exit.leftX,
                        exit.top, exit.lineHeight, exit.spacing,
                        exitGradientEffects(exit, 0),
                        Integer.MAX_VALUE, base, base, exit.motion, 0, 0f, 0f, 0f);
            }
        }
    }

    /**
     * 折行溢出的行和翻译在高亮新行之后绘制，否则被折行的退场行会丢失
     * 被下一行遮住的额外行。
     */
    private static void drawFragmentExitOverflow(GuiGraphics graphics) {
        for (FragmentExit exit : fragmentExits) {
            int base = 0xFF000000 | exit.color;
            if (exit.text.size() > 1) {
                int charBase = exit.text.get(0).length();
                int red = exit.color >> 16 & 0xFF;
                int green = exit.color >> 8 & 0xFF;
                int blue = exit.color & 0xFF;
                int outlineRgb = (Math.round(red + (255 - red) * 0.2f) << 16)
                        | (Math.round(green + (255 - green) * 0.2f) << 8)
                        | Math.round(blue + (255 - blue) * 0.2f);
                for (int rowIndex = 1; rowIndex < exit.text.size(); rowIndex++) {
                    String overflow = exit.text.get(rowIndex);
                    float rowTop = exit.top + rowIndex * exit.lineHeight;
                    if (exit.outlineWidth > 0.05f && exit.outlineOpacity > 0.01f) {
                        int width = Minecraft.getInstance().getWindow().getGuiScaledWidth();
                        int height = Minecraft.getInstance().getWindow().getGuiScaledHeight();
                        LyricGlowRenderer.beginSource(width, height);
                        LyricLineRenderer.drawSegmentsMotion(graphics,
                                List.of(overflow), exit.leftX, rowTop,
                                exit.lineHeight, exit.spacing, LyricEffects.NONE,
                                Integer.MAX_VALUE, 0xFFFFFFFF, 0xFFFFFFFF,
                                exit.motion, charBase, 0f, 0f, 0f);
                        LyricGlowRenderer.endOutline(graphics, outlineRgb,
                                exit.outlineOpacity, exit.outlineWidth);
                    }
                    LyricLineRenderer.drawSegmentsMotion(graphics,
                            List.of(overflow), exit.leftX, rowTop,
                            exit.lineHeight, exit.spacing,
                            exitGradientEffects(exit, rowIndex),
                            Integer.MAX_VALUE, base, base, exit.motion,
                            charBase, 0f, 0f, 0f);
                    charBase += overflow.length();
                }
            }
            if (!exit.translation.isEmpty()) {
                LyricLineRenderer.drawSegmentsMotion(graphics, exit.translation,
                        exit.leftX, exit.translationTop, exit.translationHeight,
                        exit.spacing, LyricEffects.NONE, Integer.MAX_VALUE,
                        exit.translationColor, exit.translationColor,
                        exit.motion, exit.textLength, 0f, 0f, 0f);
            }
        }
    }

    private static LyricEffects exitRowEffects(FragmentExit exit, int row) {
        return row >= 0 && row < exit.rowEffects.size()
                ? exit.rowEffects.get(row) : exit.effects;
    }

    private static LyricEffects exitGradientEffects(FragmentExit exit, int row) {
        LyricEffects effect = exitRowEffects(exit, row);
        if (!effect.gradient()) {
            return effect;
        }
        return effect.shiftGradient(
                exit.gradientProgress * effect.gradientBand());
    }

    private static LyricGlyphMotion copyMotion(LyricGlyphMotion source) {
        LyricGlyphMotion copy = new LyricGlyphMotion(source.length());
        System.arraycopy(source.offsetX, 0, copy.offsetX, 0, source.length());
        System.arraycopy(source.offsetY, 0, copy.offsetY, 0, source.length());
        System.arraycopy(source.offsetZ, 0, copy.offsetZ, 0, source.length());
        System.arraycopy(source.rotX, 0, copy.rotX, 0, source.length());
        System.arraycopy(source.rotY, 0, copy.rotY, 0, source.length());
        System.arraycopy(source.rotZ, 0, copy.rotZ, 0, source.length());
        System.arraycopy(source.scale, 0, copy.scale, 0, source.length());
        System.arraycopy(source.charAlpha, 0, copy.charAlpha, 0, source.length());
        copy.alpha = source.alpha;
        copy.cameraX = source.cameraX;
        copy.cameraY = source.cameraY;
        return copy;
    }

    private static float randomRange(float min, float max) {
        return min + fragmentRandom.nextFloat() * (max - min);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static long lineIndexSeed() {
        return fragmentLineIndex * 0x9E3779B9L;
    }

    private static void updateSpring(float[] position, float[] velocity, int index,
                                     float target, float stiffness, float damping,
                                     float dt) {
        float acceleration = (target - position[index]) * stiffness;
        velocity[index] += acceleration * dt;
        velocity[index] *= (float) Math.exp(-damping * dt);
        position[index] += velocity[index] * dt;
        if (Math.abs(position[index] - target) < 0.01f
                && Math.abs(velocity[index]) < 0.01f) {
            position[index] = target;
            velocity[index] = 0f;
        }
    }

    /** 已完整唱出的字符数，加上当前正在唱的字符。 */
    private record SungInfo(int fullChars, String currentChar, float currentProgress) {
    }

    /** 为单行退场淡出捕获的顶部显示行。 */
    private record RowSnapshot(List<String> segments, List<String> translation,
                               float y, float lineHeight, float translationHeight,
                               int color) {
    }

    /** 水波切句时保留的旧当前行（当前字号、渐变、描边和发光）。 */
    private record WaterSnapshot(int lineIndex, List<String> text,
                                 List<String> translation, float lineHeight,
                                 float translationHeight, float spacing,
                                 List<LyricEffects> effects, int sungColor,
                                 int unsungColor, int translationColor,
                                 float outlineWidth, float outlineOpacity,
                                 int outlineColor, float glowRadius,
                                 float glowStrength, float[] offsetY,
                                 float[] stretchY) {
    }

    /** 已退到上下文的旧当前行逐字运动姿态。 */
    private record RetiredWaterMotion(float[] offsetY, float[] stretchY) {
    }

    /** 离开视窗顶部、跟随块栈上移并淡出的旧行；不参与新布局。 */
    private record LeavingTop(LyricBlockStack.Block block, float startY,
                              int anchorLineIndex, float topToSecond) {
    }

    /** 切句后正在散开退场的完整碎片行。 */
    private static final class FragmentExit {
        LyricGlyphMotion motion;
        List<String> text;
        List<String> translation;
        int textLength;
        float top;
        float lineHeight;
        float spacing;
        float translationTop;
        float translationHeight;
        int color;
        LyricEffects effects;
        List<LyricEffects> rowEffects;
        int sungColor;
        int unsungColor;
        int translationColor;
        int glowColor;
        float glowRadius;
        float glowStrength;
        float outlineWidth;
        float outlineOpacity;
        long startNanos;
        long lastNanos;
        float lifetimeSec;
        float gradientProgress;
        float gradientPassMs;
        float leftX;
        float[] vx, vy, vz, vrx, vry, vrz, vs;
        float[] tx, ty, tz, trx, try_, trz, ts;
        boolean[] active;
        int[] delayIndex;
        float[] baseAlpha;
        float[] idleX, idleY, idleZ, idleScale;
        long[] nextIdle;
    }

    /**
     * 行结束前 0.5 秒内，渐变边界以歌词自身速度走完最后 {@code rowBand} 像素
     * 所需的时间。
     */
    private static float gradientPassDurationMs(QrcLyric.Line line, String row,
                                                float rowWidth, float rowBand) {
        long end = line.startMs() + line.durationMs();
        if (line.durationMs() <= 0L) {
            return GRADIENT_PASS_FALLBACK_MS;
        }
        long windowStart = Math.max(line.startMs(), end - 500L);
        float windowSec = (end - windowStart) / 1000f;
        int length = line.text().length();
        if (windowSec < 0.05f || length <= 0) {
            return GRADIENT_PASS_FALLBACK_MS;
        }
        SungInfo before = sungInfo(line, windowStart, length);
        float charsBefore = before.fullChars() + before.currentProgress();
        float charsPerSec = Math.max(0f, length - charsBefore) / windowSec;
        float charWidth = rowWidth / Math.max(1, row.length());
        float pixelsPerSec = charsPerSec * charWidth;
        if (pixelsPerSec <= 1f) {
            return GRADIENT_PASS_FALLBACK_MS;
        }
        float durationMs = rowBand / pixelsPerSec * 1000f;
        return Math.max(80f, Math.min(1200f, durationMs));
    }

    /**
     * 当前句的逐字进度已经走完、但下一句尚未开始时，提前把下一句作为当前句展示。
     * 只在正文内推进；调用方已经排除了正文前预览和没有正文的歌词。
     */
    private static int advanceCompletedLine(List<QrcLyric.Line> lines, int index,
                                            long progressMs) {
        while (index + 1 < lines.size()) {
            QrcLyric.Line current = lines.get(index);
            if (progressMs >= lines.get(index + 1).startMs()) {
                break;
            }
            int length = current.text().length();
            if (length <= 0 || sungInfo(current, progressMs, length).fullChars() < length) {
                break;
            }
            index++;
        }
        return index;
    }

    /**
     * 统计已完整唱出的字符数，并返回正在唱的字符。
     *
     * <p>QRC 的单词偏移是绝对时间（从歌曲开头算起）。</p>
     */
    private static SungInfo sungInfo(QrcLyric.Line line, long positionMs, int lineLength) {
        int chars = 0;
        for (QrcLyric.Word word : line.words()) {
            String wordText = word.text();
            if (wordText.isEmpty()) {
                continue;
            }
            if (word.offsetMs() + word.durationMs() <= positionMs) {
                chars += wordText.length();
                continue;
            }
            if (word.offsetMs() > positionMs) {
                String next = wordText.substring(0, 1);
                return new SungInfo(Math.min(chars, lineLength), next, 0f);
            }
            float progress = (positionMs - word.offsetMs())
                    / (float) Math.max(1L, word.durationMs());
            progress = Math.max(0f, Math.min(1f, progress));
            int wordChars = wordText.length();
            int whole = (int) Math.floor(wordChars * (double) progress);
            chars += whole;
            String current = whole < wordChars ? wordText.substring(whole, whole + 1) : "";
            float currentProgress = whole < wordChars
                    ? (float) (wordChars * (double) progress - whole) : 0f;
            return new SungInfo(Math.min(chars, lineLength), current, currentProgress);
        }
        return new SungInfo(Math.min(chars, lineLength), "", 0f);
    }
}
