package io.github.ssbaxys.lumina.render;

/**
 * Поверхность рисования для виджетов. Виджеты знают только этот интерфейс,
 * поэтому один и тот же код работает на любой версии Minecraft.
 *
 * <p>Трансформации — перенос и масштаб (без поворота), состояние сохраняется через
 * {@link #save()}/{@link #restore()} вместе с клипом, прозрачностью и режимом смешивания.</p>
 */
public interface Canvas {
    void save();

    void restore();

    void translate(float dx, float dy);

    void scale(float sx, float sy);

    /** Пересекает текущую область отсечения с прямоугольником (в локальных координатах). */
    void clipRect(float x, float y, float w, float h);

    void multiplyOpacity(float factor);

    float opacity();

    /** Режим смешивания для всего, что рисуется дальше (до {@link #restore()}). Текст всегда обычный. */
    void setBlendMode(BlendMode mode);

    BlendMode blendMode();

    /**
     * Фильтр цвета для всего, что рисуется дальше ({@code null} — без фильтра): режимы для дальтоников и т. п.
     * Не входит в {@link #save()}/{@link #restore()} — его ставит и снимает корень интерфейса на кадр.
     * По умолчанию бэкенд фильтры не поддерживает и вызов ничего не делает.
     */
    default void setColorFilter(ColorFilter filter) {
    }

    default ColorFilter colorFilter() {
        return null;
    }

    /**
     * Отсечение по скруглённому прямоугольнику: всё, что нарисовано до парного {@link #restore()}, видно только
     * внутри фигуры. Бэкенд, который не умеет точную маску ({@link #supportsRoundClip()} = {@code false}),
     * отсекает по обычному прямоугольнику — углы тогда не скругляются.
     */
    default void clipRoundRect(float x, float y, float w, float h, Radii radii) {
        clipRect(x, y, w, h);
    }

    /** Умеет ли бэкенд точно отсекать по скруглённой фигуре ({@link #clipRoundRect}). */
    default boolean supportsRoundClip() {
        return false;
    }

    /**
     * 以 SDF 遮罩直接裁切后续绘制，不抓取、不回填帧快照。
     *
     * <p>圆角覆盖率在每个绘制着色器的片元阶段计算，适合天气、粒子这类半透明且层叠的内容；
     * 不会把主帧或整张图层复制到纹理，也不会改变原始混合结果。当前后端覆盖填充/描边形状、
     * 普通四边形/线段与圆角纹理；文本和物品不在此遮罩内，仍应使用 {@link #clipRoundRect}。</p>
     *
     * <p>矩形边界仍由调用方已有的矩形裁剪/宿主 scissor 约束。这个方法只负责圆角遮罩，
     * 因此不调用 {@code clipRect}，避免把宿主窗口再次变成硬矩形裁剪。</p>
     */
    default void clipRoundRectShader(float x, float y, float w, float h, Radii radii) {
        clipRoundRect(x, y, w, h, radii);
    }

    /** 后端是否支持 {@link #clipRoundRectShader} 的无快照 SDF 圆角遮罩。 */
    default boolean supportsRoundClipShader() {
        return false;
    }

    /**
     * Размыть то, что уже нарисовано под прямоугольником («матовое стекло», CSS {@code backdrop-filter: blur}).
     * {@code radius} — сила размытия в пикселях. Без поддержки бэкенда ({@link #supportsBackdropBlur()})
     * рисуется полупрозрачная матовая подложка ({@link #frostedFallback}).
     */
    default void drawBackdropBlur(float x, float y, float w, float h, Radii radii, float radius) {
        frostedFallback(this, x, y, w, h, radii, radius);
    }

    /** Умеет ли бэкенд настоящее размытие фона ({@link #drawBackdropBlur}). */
    default boolean supportsBackdropBlur() {
        return false;
    }

    /**
     * 玻璃边缘的折射高光：按圆角 SDF 的法线叠加多组高光，并从同一个元素刚刚通过
     * {@link #drawBackdropBlur} 捕获的模糊背景中沿法线方向取样折射颜色。后端不支持或没有可用背景时
     * 降级为渐变描边。
     */
    default void drawGlassRim(float x, float y, float w, float h, Radii radii, float width) {
    }

    /** 丢弃最近一次 {@link #drawBackdropBlur} 捕获的背景，避免相邻元素误用。 */
    default void clearBackdropBlur() {
    }

    /**
     * Запасной вид размытия: светлая полупрозрачная заливка с бликом сверху. Чем больше радиус, тем она
     * плотнее, поэтому фон за карточкой всё равно «приглушается», как за матовым стеклом.
     */
    static void frostedFallback(Canvas canvas, float x, float y, float w, float h, Radii radii, float radius) {
        if (radius <= 0f || w <= 0f || h <= 0f) {
            return;
        }
        float k = Math.min(1f, radius / 12f);
        int top = Color.withAlpha(0xFFDDE4F0, (int) (0x18 + 0x30 * k));
        int bottom = Color.withAlpha(0xFF9AA6BC, (int) (0x14 + 0x28 * k));
        canvas.fillRoundRect(x, y, w, h, radii, Brush.vertical(top, bottom));
        float glare = Math.min(h, Math.max(2f, h * 0.35f));
        canvas.fillRoundRect(x, y, w, glare, radii == null ? Radii.ZERO : new Radii(radii.topLeft(), radii.topRight(), 0f, 0f),
                Brush.vertical(Color.withAlpha(0xFFFFFFFF, (int) (0x10 * k + 0x06)), 0x00FFFFFF));
    }

    /** Попадает ли прямоугольник в видимую область. Для отсечения невидимых поддеревьев. */
    boolean isVisible(float x, float y, float w, float h);

    // ---------------------------------------------------------------- прямоугольники

    void fillRect(float x, float y, float w, float h, int argb);

    void fillRect(float x, float y, float w, float h, Brush brush);

    void fillRoundRect(float x, float y, float w, float h, Radii radii, Brush brush);

    void strokeRoundRect(float x, float y, float w, float h, Radii radii, float width, int argb);

    /** Обводка градиентом (например, переливающаяся радужная рамка). */
    void strokeRoundRect(float x, float y, float w, float h, Radii radii, float width, Brush brush);

    void drawShadow(float x, float y, float w, float h, Radii radii, Shadow shadow);

    /**
     * 只画在元素轮廓外侧的阴影（CSS 外阴影语义）。半透明玻璃卡片不会让自身阴影透过内部；
     * 默认实现退回 {@link #drawShadow}，由后端决定是否支持精确裁切。
     */
    default void drawOuterShadow(float x, float y, float w, float h, Radii radii, Shadow shadow) {
        drawShadow(x, y, w, h, radii, shadow);
    }

    /** Тень с аддитивным смешиванием — свечение, которое не темнит фон, а подсвечивает его. */
    default void drawGlow(float x, float y, float w, float h, Radii radii, Shadow glow) {
        BlendMode prev = blendMode();
        setBlendMode(BlendMode.ADD);
        drawShadow(x, y, w, h, radii, glow);
        setBlendMode(prev);
    }

    // ---------------------------------------------------------------- круги и дуги

    default void fillCircle(float cx, float cy, float radius, Brush brush) {
        fillRoundRect(cx - radius, cy - radius, 2f * radius, 2f * radius, Radii.all(radius), brush);
    }

    default void strokeCircle(float cx, float cy, float radius, float width, Brush brush) {
        strokeRoundRect(cx - radius, cy - radius, 2f * radius, 2f * radius, Radii.all(radius), width, brush);
    }

    /**
     * Дуга окружности толщиной {@code width}: от угла {@code startDeg} (0 — «12 часов», по часовой)
     * на {@code sweepDeg} градусов, цвет плавно идёт от {@code from} к {@code to}. Кольцевые индикаторы,
     * спиннеры, диаграммы.
     */
    void drawArc(float cx, float cy, float radius, float width, float startDeg, float sweepDeg, int from, int to);

    // ---------------------------------------------------------------- произвольные фигуры

    /** Отрезок толщиной {@code width}. */
    void drawLine(float x0, float y0, float x1, float y1, float width, int argb);

    void fillTriangle(float x0, float y0, float x1, float y1, float x2, float y2, int argb);

    /** Произвольный выпуклый четырёхугольник со своим цветом в каждой вершине. */
    void fillQuad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3,
                  int c0, int c1, int c2, int c3);

    // ---------------------------------------------------------------- текст и текстуры

    void drawText(String text, float x, float y, int argb, boolean shadow);

    void drawTexture(TextureRef texture, float x, float y, float w, float h,
                     float u0, float v0, float u1, float v1, int tint);

    /** Текстура целиком в прямоугольнике. */
    default void drawTexture(TextureRef texture, float x, float y, float w, float h, int tint) {
        drawTexture(texture, x, y, w, h, 0f, 0f, 1f, 1f, tint);
    }

    /**
     * Часть текстуры (u0..u1, v0..v1) в прямоугольнике со скруглёнными углами. По умолчанию фигура
     * режется на горизонтальные полосы-трапеции, поэтому работает на любом бэкенде без трафарета.
     */
    default void drawTextureRounded(TextureRef texture, float x, float y, float w, float h,
                                    float u0, float v0, float u1, float v1, Radii radii, int tint) {
        if (w <= 0f || h <= 0f) {
            return;
        }
        float max = Math.min(w, h) / 2f;
        float tl = radii == null ? 0f : Math.min(radii.topLeft(), max);
        float tr = radii == null ? 0f : Math.min(radii.topRight(), max);
        float br = radii == null ? 0f : Math.min(radii.bottomRight(), max);
        float bl = radii == null ? 0f : Math.min(radii.bottomLeft(), max);
        if (tl <= 0f && tr <= 0f && br <= 0f && bl <= 0f) {
            drawTexture(texture, x, y, w, h, u0, v0, u1, v1, tint);
            return;
        }
        float top = Math.max(tl, tr);
        float bottom = Math.max(bl, br);
        int topSteps = Math.max(2, Math.min(10, (int) Math.ceil(top / 1.5f)));
        int bottomSteps = Math.max(2, Math.min(10, (int) Math.ceil(bottom / 1.5f)));
        float prev = 0f;
        for (int i = 1; i <= topSteps; i++) {
            float yy = top * i / topSteps;
            roundedStrip(texture, x, y, w, h, u0, v0, u1, v1, tl, tr, br, bl, prev, yy, tint);
            prev = yy;
        }
        if (h - bottom > prev) {
            roundedStrip(texture, x, y, w, h, u0, v0, u1, v1, tl, tr, br, bl, prev, h - bottom, tint);
            prev = h - bottom;
        }
        for (int i = 1; i <= bottomSteps; i++) {
            float yy = h - bottom + bottom * i / bottomSteps;
            if (yy > prev) {
                roundedStrip(texture, x, y, w, h, u0, v0, u1, v1, tl, tr, br, bl, prev, yy, tint);
                prev = yy;
            }
        }
    }

    /**
     * 画一张圆角纹理：后端支持时用圆角矩形 SDF 在显示分辨率上做抗锯齿；
     * 不支持时回退到 {@link #drawTextureRounded} 的分条裁剪。
     */
    default void drawTextureRoundedAA(TextureRef texture, float x, float y, float w, float h,
                                      float u0, float v0, float u1, float v1, Radii radii, int tint) {
        drawTextureRounded(texture, x, y, w, h, u0, v0, u1, v1, radii, tint);
    }

    private void roundedStrip(TextureRef texture, float x, float y, float w, float h,
                              float u0, float v0, float u1, float v1,
                              float tl, float tr, float br, float bl, float ya, float yb, int tint) {
        float la = roundedInset(ya, h, tl, bl);
        float lb = roundedInset(yb, h, tl, bl);
        float ra = w - roundedInset(ya, h, tr, br);
        float rb = w - roundedInset(yb, h, tr, br);
        float du = (u1 - u0) / w;
        float dv = (v1 - v0) / h;
        drawTextureQuad(texture,
                x + la, y + ya, x + lb, y + yb, x + rb, y + yb, x + ra, y + ya,
                u0 + la * du, v0 + ya * dv, u0 + lb * du, v0 + yb * dv,
                u0 + rb * du, v0 + yb * dv, u0 + ra * du, v0 + ya * dv, tint);
    }

    /** Отступ края скруглённого прямоугольника от его стороны на высоте {@code yy}. */
    private static float roundedInset(float yy, float h, float rTop, float rBottom) {
        if (rTop > 0f && yy < rTop) {
            float d = rTop - yy;
            return rTop - (float) Math.sqrt(Math.max(0f, rTop * rTop - d * d));
        }
        if (rBottom > 0f && yy > h - rBottom) {
            float d = yy - (h - rBottom);
            return rBottom - (float) Math.sqrt(Math.max(0f, rBottom * rBottom - d * d));
        }
        return 0f;
    }

    /**
     * Текстура на произвольном выпуклом четырёхугольнике (вершины по порядку обхода, UV для каждой):
     * изометрические кубики, наклонённые и повёрнутые спрайты.
     */
    void drawTextureQuad(TextureRef texture,
                         float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3,
                         float u0, float v0, float u1, float v1, float u2, float v2, float u3, float v3, int tint);

    /**
     * Предмет игры (как в инвентаре, в том числе 3D-блоки): {@code drawItem("minecraft:tnt", x, y, 32)}.
     * Прозрачность и режим смешивания на предметы не действуют.
     */
    void drawItem(String itemId, float x, float y, float size);

    /**
     * Предмет с переливом зачарования ({@code glint}). Бэкенд без поддержки перелива рисует обычный предмет.
     */
    default void drawItem(String itemId, float x, float y, float size, boolean glint) {
        drawItem(itemId, x, y, size);
    }

    /**
     * Предмет по «родной» стопке платформы ({@code ItemStack} игры, см. {@code Stack.platformStack()}): бэкенд,
     * который её понимает, рисует предмет точно (цвет зелья, голова игрока); иначе — как {@link #drawItem} по id.
     */
    default void drawPlatformItem(Object platformStack, String itemId, float x, float y, float size, boolean glint) {
        drawItem(itemId, x, y, size, glint);
    }

    /**
     * Предмет в 3D, повёрнутый вокруг своего центра: {@code yaw} — вокруг вертикали, {@code pitch} — наклон к
     * зрителю (градусы). Вписан в квадрат {@code size × size} с левым верхним углом в (x, y). По умолчанию —
     * плоская иконка без поворота.
     */
    default void drawItem3d(String itemId, float x, float y, float size, float yaw, float pitch, boolean glint) {
        drawItem(itemId, x, y, size, glint);
    }

    /** Тип сущности, под которым {@link #drawEntity} рисует самого игрока (с его бронёй и предметами в руках). */
    String PLAYER = "minecraft:player";

    /**
     * Сущность игры ({@code "minecraft:zombie"}) в 3D, как в окне инвентаря: вписана в квадрат
     * {@code size × size} с левым верхним углом в (x, y), ногами вниз. {@code yaw} — поворот вокруг вертикали
     * (0 — лицом к зрителю, плюс — поворот влево), {@code pitch} — наклон камеры (плюс — взгляд сверху).
     * {@link #PLAYER} — локальный игрок. По умолчанию бэкенд сущности не рисует.
     *
     * @param options поза головы, детёныш, снаряжение; {@code null} — {@link EntityOptions#DEFAULT}
     */
    default void drawEntity(String entityTypeId, float x, float y, float size, float yaw, float pitch,
                            EntityOptions options) {
    }

    /** Локальный игрок в его броне и с предметами в руках (то же, что {@code drawEntity(PLAYER, …)}). */
    default void drawPlayer(float x, float y, float size, float yaw, float pitch, EntityOptions options) {
        drawEntity(PLAYER, x, y, size, yaw, pitch, options);
    }

    TextMetrics textMetrics();
}
