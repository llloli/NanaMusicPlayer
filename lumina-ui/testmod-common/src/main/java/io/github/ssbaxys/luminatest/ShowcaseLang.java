package io.github.ssbaxys.luminatest;

import io.github.ssbaxys.lumina.i18n.I18n;
import io.github.ssbaxys.lumina.i18n.Translations;

/**
 * Переводы витрины, заданные из кода: ключ, английский, русский; китайский (упрощённый) добавлен
 * отдельным блоком {@link #chinese()}, чтобы не дублировать трёхъязычные вызовы выше. Так же можно
 * положить их в lang-файлы мода ({@code assets/<мод>/lang/<код>.json}) — библиотека читает оба источника.
 */
final class ShowcaseLang {
    private static final String PREFIX = "luminatest.";
    private static boolean registered;
    private static Translations en;
    private static Translations ru;
    private static Translations zh;

    private ShowcaseLang() {
    }

    static void register() {
        if (registered) {
            return;
        }
        registered = true;
        I18n.declareLanguage("en_us", "English");
        I18n.declareLanguage("ru_ru", "Русский");
        I18n.declareLanguage("zh_cn", "简体中文");
        en = I18n.translations("en_us");
        ru = I18n.translations("ru_ru");
        zh = I18n.translations("zh_cn");

        t("nav.overview",
                "Overview",
                "Обзор");
        t("nav.layout",
                "Layout",
                "Раскладка");
        t("nav.style",
                "Styles & themes",
                "Стили и темы");
        t("nav.anim",
                "Animations",
                "Анимации");
        t("nav.input",
                "Input & events",
                "Ввод и события");
        t("nav.data",
                "Data",
                "Данные");
        t("nav.perf",
                "Performance",
                "Производительность");
        t("nav.colors",
                "Colors",
                "Цвета");
        t("nav.gradients",
                "Gradients",
                "Градиенты");
        t("nav.effects",
                "Effects",
                "Эффекты");
        t("nav.markdown",
                "Markdown",
                "Markdown");
        t("nav.markup",
                "HTML & CSS",
                "HTML и CSS");
        t("nav.blocks",
                "Blocks",
                "Блоки");
        t("nav.modern",
                "Modern style",
                "Современный стиль");
        t("nav.structures",
                "3D builds",
                "3D-постройки");
        t("nav.fields",
                "Text fields",
                "Поля ввода");
        t("nav.buttons",
                "Buttons & checkboxes",
                "Кнопки и флажки");
        t("nav.components",
                "Components",
                "Компоненты");
        t("nav.windows",
                "Windows & wallpapers",
                "Окна и обои");
        t("nav.popups",
                "Menus & tooltips",
                "Меню и подсказки");
        t("nav.datatools",
                "Lists, forms, book",
                "Списки, формы, книга");
        t("nav.themes",
                "Themes & accessibility",
                "Темы и доступность");
        t("nav.items",
                "Items & mobs",
                "Предметы и мобы");
        t("nav.hud",
                "HUD & game data",
                "HUD и данные игры");
        t("nav.tools",
                "Maps, blur, settings",
                "Карты, размытие, настройки");
        t("subtitle",
                "feature showcase",
                "витрина возможностей");
        t("light_theme",
                "Light theme",
                "Светлая тема");
        t("close",
                "Close",
                "Закрыть");
        t("overview.welcome",
                "Welcome to Lumina UI",
                "Добро пожаловать в Lumina UI");
        t("overview.tagline",
                "Beautiful, fast and flexible interfaces for Minecraft",
                "Красивые, быстрые и гибкие интерфейсы для Minecraft");
        t("overview.versions",
                "1.20.1 Forge  •  1.21.1 NeoForge  •  the same UI code",
                "1.20.1 Forge  •  1.21.1 NeoForge  •  один и тот же код UI");
        t("card.sdf.title",
                "SDF rendering",
                "SDF-рендер");
        t("card.sdf.1",
                "Rounded corners, borders,",
                "Скругления, обводки,");
        t("card.sdf.2",
                "soft shadows, gradients",
                "мягкие тени, градиенты");
        t("card.flex.title",
                "Flex layout",
                "Flex-раскладка");
        t("card.flex.1",
                "Rows, columns, grow,",
                "Строки, колонки, grow,");
        t("card.flex.2",
                "alignment, layers",
                "выравнивание, слои");
        t("card.anim.title",
                "Animations",
                "Анимации");
        t("card.anim.1",
                "Tweens, springs and",
                "Твины, пружины и");
        t("card.anim.2",
                "smooth style changes",
                "плавные смены стиля");
        t("card.style.title",
                "Styles & themes",
                "Стили и темы");
        t("card.style.1",
                "Hover/pressed states,",
                "Состояния hover/pressed,");
        t("card.style.2",
                "dark and light theme",
                "тёмная и светлая тема");
        t("card.events.title",
                "Events",
                "События");
        t("card.events.1",
                "Capture and bubbling,",
                "Захват и всплытие,");
        t("card.events.2",
                "focus, keyboard",
                "фокус, клавиатура");
        t("card.reactive.title",
                "Reactivity",
                "Реактивность");
        t("card.reactive.1",
                "Signals and computed",
                "Сигналы и вычисляемые");
        t("card.reactive.2",
                "values for your data",
                "значения для данных");
        t("overview.language",
                "Interface language",
                "Язык интерфейса");
        t("overview.language.hint",
                "Switches on the fly, independent of the game language; the choice is saved",
                "Меняется на лету, независимо от языка игры; выбор сохраняется");
        t("overview.language.current",
                "Current: %s",
                "Сейчас: %s");
        t("overview.language.file",
                "From the mod lang file: %s",
                "Из lang-файла мода: %s");
        t("overview.where",
                "Where to open this showcase",
                "Где открыть эту витрину");
        t("overview.where.key",
                "•  K key in a world (rebindable in Controls)",
                "•  Клавиша K в мире (настраивается в управлении)");
        t("overview.where.command",
                "•  The /luminatest command",
                "•  Команда /luminatest");
        t("overview.where.button",
                "•  The «Lumina» button in the title and pause menus",
                "•  Кнопка «Lumina» в главном меню и меню паузы");
        t("overview.try",
                "Try it",
                "Попробуйте");
        t("overview.try.hint",
                "The cards above react to hover — it is just the «card» theme style.",
                "Карточки выше реагируют на наведение — это просто стиль темы «card».");
        t("overview.try.text",
                "Sections on the left: each one shows a part of the library.",
                "Слева разделы: каждый показывает свою часть библиотеки.");
        t("overview.language.auto",
                "Same as game",
                "Как в игре");
        t("layout.centered",
                "Centered (StackLayout)",
                "По центру (StackLayout)");
        t("layout.header",
                "header",
                "шапка");
        t("layout.menu",
                "menu",
                "меню");
        t("layout.content",
                "content (grow)",
                "содержимое (grow)");
        t("layout.side",
                "sidebar",
                "панель");
        t("layout.footer",
                "footer",
                "подвал");
        t("layout.justify.hint",
                "Distribution along the main axis",
                "Распределение по главной оси");
        t("layout.grow.hint",
                "Free space is split 1 : 2 : 3",
                "Свободное место делится в пропорции 1 : 2 : 3");
        t("layout.align.hint",
                "Alignment along the cross axis",
                "Выравнивание по поперечной оси");
        t("layout.layers",
                "Layers and absolute positions",
                "Слои и абсолютные позиции");
        t("layout.nested",
                "Nested layouts",
                "Вложенные раскладки");
        t("layout.nested.hint",
                "The classic page scheme built from rows and columns",
                "Классическая схема страницы из строк и колонок");
        t("style.pill",
                "pill",
                "пилюля");
        t("style.mixed",
                "mixed",
                "разные");
        t("style.none",
                "none",
                "нет");
        t("style.small",
                "small",
                "малая");
        t("style.large",
                "large",
                "большая");
        t("style.glow",
                "glow",
                "свечение");
        t("style.hard",
                "hard",
                "жёсткая");
        t("style.solid",
                "solid",
                "сплошная");
        t("style.vertical",
                "vertical",
                "вертикальный");
        t("style.horizontal",
                "horizontal",
                "горизонтальный");
        t("style.fade",
                "to transparent",
                "в прозрачность");
        t("style.border",
                "border",
                "обводка");
        t("style.hover",
                "hover me",
                "наведи");
        t("style.press",
                "press me",
                "нажми");
        t("style.color",
                "color",
                "цвет");
        t("style.accent",
                "Accent:",
                "Акцент:");
        t("style.radii",
                "Rounded corners",
                "Скругления");
        t("style.radii.hint",
                "Each corner can have its own radius",
                "Каждый угол может иметь свой радиус");
        t("style.shadows",
                "Shadows",
                "Тени");
        t("style.shadows.hint",
                "Soft shadows are drawn by a shader, no textures",
                "Мягкие тени рисуются шейдером, без текстур");
        t("style.states",
                "States and transitions",
                "Состояния и переходы");
        t("style.states.hint",
                "Style variants for hover/pressed with a smooth transition",
                "Варианты стиля для hover/pressed с плавным переходом");
        t("style.theme",
                "Theme",
                "Тема");
        t("style.theme.hint",
                "Theme switching on the fly: styles blend smoothly",
                "Переключение темы на лету: стили перетекают плавно");
        t("style.inherited",
                "Inherited accent",
                "Наследуемый акцент");
        t("style.inherited.hint",
                "ACCENT_COLOR is set on the root and inherited by every widget",
                "ACCENT_COLOR задаётся на корне и наследуется всеми виджетами");
        t("style.fills",
                "Fills and borders",
                "Заливки и обводки");
        t("anim.run",
                "Run",
                "Запустить");
        t("anim.springs.tip",
                "A spring can be redirected midway — press twice",
                "Пружину можно перенаправить на полпути — нажмите дважды");
        t("anim.morph.label",
                "Style with a transition",
                "Стиль с переходом");
        t("anim.morph.button",
                "Change",
                "Изменить");
        t("anim.easing",
                "Easing functions",
                "Функции плавности");
        t("anim.easing.hint",
                "Same duration — different character of motion",
                "Одинаковая длительность — разный характер движения");
        t("anim.springs",
                "Springs",
                "Пружины");
        t("anim.springs.hint",
                "Physics: stiffness and damping instead of duration",
                "Физика: жёсткость и затухание вместо длительности");
        t("anim.morph",
                "A style transition that affects layout",
                "Переход стиля, влияющий на раскладку");
        t("anim.morph.hint",
                "Padding animates, neighbours shift smoothly",
                "Отступы анимируются, соседи плавно сдвигаются");
        t("anim.endless",
                "Endless animation",
                "Бесконечная анимация");
        t("anim.endless.hint",
                "A custom Animation in the root animator; stops by itself on close",
                "Своя Animation в аниматоре корня; останавливается сама при закрытии");
        t("anim.progress",
                "Smooth progress",
                "Плавный прогресс");
        t("anim.idle",
                "The animator is empty when nothing moves",
                "Аниматор пуст, когда ничего не движется");
        t("input.click",
                "Click",
                "Клик");
        t("input.reset",
                "Reset",
                "Сброс");
        t("input.pressed",
                "Pressed: %s",
                "Нажато: %s");
        t("input.first",
                "First",
                "Первая");
        t("input.second",
                "Second",
                "Вторая");
        t("input.third",
                "Third",
                "Третья");
        t("input.clicks",
                "Clicks",
                "Клики");
        t("input.drag",
                "Dragging",
                "Перетаскивание");
        t("input.drag.hint",
                "Pointer capture: DRAG goes to the element that was pressed",
                "Захват указателя: DRAG приходит тому, на ком нажали");
        t("input.focus",
                "Focus and keyboard",
                "Фокус и клавиатура");
        t("input.focus.hint",
                "Tab / Shift+Tab move focus, Enter or Space press the button",
                "Tab / Shift+Tab переключают фокус, Enter или пробел нажимают кнопку");
        t("input.log",
                "Event log",
                "Журнал событий");
        t("input.log.hint",
                "Capture (parent) fires before bubbling (target)",
                "Захват (родитель) срабатывает раньше всплытия (цель)");
        t("input.drag.handle",
                "Drag me",
                "Тащи меня");
        t("input.zone",
                "Hover, click, scroll the wheel",
                "Наведи, кликни, покрути колесо");
        t("input.log.capture",
                "capture  click  (parent)",
                "capture  click  (родитель)");
        t("input.log.press",
                "press    button %s",
                "press    кнопка %s");
        t("input.log.release",
                "release  button %s",
                "release  кнопка %s");
        t("input.log.bubble",
                "bubble   click  (target)",
                "bubble   click  (цель)");
        t("input.log.scroll.up",
                "scroll   up",
                "scroll   вверх");
        t("input.log.scroll.down",
                "scroll   down",
                "scroll   вниз");
        t("input.key.prompt",
                "Press any key",
                "Нажмите любую клавишу");
        t("input.key.code",
                "Key: code %s",
                "Клавиша: код %s");
        t("data.volume",
                "Volume: %s%%",
                "Громкость: %s%%");
        t("data.action",
                "Action",
                "Действие");
        t("data.on",
                "Enabled",
                "Включено");
        t("data.off",
                "Disabled",
                "Выключено");
        t("data.add",
                "Add task",
                "Добавить задачу");
        t("data.tasks",
                "Tasks: %s",
                "Задач: %s");
        t("data.task",
                "Task #%s",
                "Задача №%s");
        t("data.binding",
                "Signal binding",
                "Привязка к сигналу");
        t("data.binding.hint",
                "The slider, text and bar read the same Signal",
                "Ползунок, текст и индикатор читают один Signal");
        t("data.computed",
                "Computed values",
                "Вычисляемые значения");
        t("data.computed.hint",
                "Computed finds its own signal dependencies",
                "Computed сам находит, от каких сигналов зависит");
        t("data.list",
                "Dynamic list",
                "Динамический список");
        t("data.list.hint",
                "Items are added and removed on the fly",
                "Элементы добавляются и удаляются на лету");
        t("data.state",
                "Widget state",
                "Состояние виджетов");
        t("perf.row",
                "A row of a big list",
                "Строка большого списка");
        t("perf.frame",
                "Frame time",
                "Время кадра");
        t("perf.frame.hint",
                "Measured right in the showcase rendering",
                "Измеряется в самой отрисовке витрины");
        t("perf.grid",
                "Animated grid",
                "Анимированная сетка");
        t("perf.grid.hint",
                "%s shapes change size and color every frame",
                "%s фигур меняют размер и цвет каждый кадр");
        t("perf.rounded",
                "Rounded (SDF shader); off — rectangles in one batch",
                "Скругления (SDF-шейдер); выкл. — прямоугольники одним батчем");
        t("perf.list",
                "Big list",
                "Большой список");
        t("perf.list.hint",
                "%s rows: layout is cached, invisible rows are skipped",
                "%s строк: раскладка кэшируется, невидимые строки не обходятся");
        t("perf.meter.empty",
                "Frame: —",
                "Кадр: —");
        t("perf.meter",
                "Frame: %s ms  •  ~%s FPS",
                "Кадр: %s мс  •  ~%s FPS");

        chinese();
    }

    /** Китайские (упрощённые) переводы витрины: тот же набор ключей, что у английского. */
    private static void chinese() {
        zh.add(PREFIX + "nav.overview", "总览");
        zh.add(PREFIX + "nav.layout", "布局");
        zh.add(PREFIX + "nav.style", "样式与主题");
        zh.add(PREFIX + "nav.anim", "动画");
        zh.add(PREFIX + "nav.input", "输入与事件");
        zh.add(PREFIX + "nav.data", "数据");
        zh.add(PREFIX + "nav.perf", "性能");
        zh.add(PREFIX + "nav.colors", "颜色");
        zh.add(PREFIX + "nav.gradients", "渐变");
        zh.add(PREFIX + "nav.effects", "特效");
        zh.add(PREFIX + "nav.markdown", "Markdown");
        zh.add(PREFIX + "nav.markup", "HTML 与 CSS");
        zh.add(PREFIX + "nav.blocks", "方块");
        zh.add(PREFIX + "nav.modern", "现代风格");
        zh.add(PREFIX + "nav.structures", "3D 建筑");
        zh.add(PREFIX + "nav.fields", "输入框");
        zh.add(PREFIX + "nav.buttons", "按钮与复选框");
        zh.add(PREFIX + "nav.components", "组件");
        zh.add(PREFIX + "nav.windows", "窗口与壁纸");
        zh.add(PREFIX + "nav.popups", "菜单与提示");
        zh.add(PREFIX + "nav.datatools", "列表、表单、书");
        zh.add(PREFIX + "nav.themes", "主题与无障碍");
        zh.add(PREFIX + "nav.items", "物品与生物");
        zh.add(PREFIX + "nav.hud", "HUD 与游戏数据");
        zh.add(PREFIX + "nav.tools", "地图、模糊、设置");
        zh.add(PREFIX + "subtitle", "功能展示");
        zh.add(PREFIX + "light_theme", "浅色主题");
        zh.add(PREFIX + "close", "关闭");
        zh.add(PREFIX + "overview.welcome", "欢迎使用 Lumina UI");
        zh.add(PREFIX + "overview.tagline", "为 Minecraft 打造的漂亮、快速、灵活的界面");
        zh.add(PREFIX + "overview.versions", "1.20.1 Forge  •  1.21.1 NeoForge  •  同一套 UI 代码");
        zh.add(PREFIX + "card.sdf.title", "SDF 渲染");
        zh.add(PREFIX + "card.sdf.1", "圆角、描边，");
        zh.add(PREFIX + "card.sdf.2", "柔和阴影、渐变");
        zh.add(PREFIX + "card.flex.title", "Flex 布局");
        zh.add(PREFIX + "card.flex.1", "行、列、grow，");
        zh.add(PREFIX + "card.flex.2", "对齐、图层");
        zh.add(PREFIX + "card.anim.title", "动画");
        zh.add(PREFIX + "card.anim.1", "补间、弹簧和");
        zh.add(PREFIX + "card.anim.2", "平滑的样式过渡");
        zh.add(PREFIX + "card.style.title", "样式与主题");
        zh.add(PREFIX + "card.style.1", "悬停/按下状态，");
        zh.add(PREFIX + "card.style.2", "深色与浅色主题");
        zh.add(PREFIX + "card.events.title", "事件");
        zh.add(PREFIX + "card.events.1", "捕获与冒泡，");
        zh.add(PREFIX + "card.events.2", "焦点、键盘");
        zh.add(PREFIX + "card.reactive.title", "响应式");
        zh.add(PREFIX + "card.reactive.1", "信号与计算值");
        zh.add(PREFIX + "card.reactive.2", "为你的数据服务");
        zh.add(PREFIX + "overview.language", "界面语言");
        zh.add(PREFIX + "overview.language.hint", "即时切换，与游戏语言无关；选择会被保存");
        zh.add(PREFIX + "overview.language.current", "当前：%s");
        zh.add(PREFIX + "overview.language.file", "来自模组 lang 文件：%s");
        zh.add(PREFIX + "overview.where", "在哪里打开这个展示");
        zh.add(PREFIX + "overview.where.key", "•  世界中按 K 键（可在控制设置中修改）");
        zh.add(PREFIX + "overview.where.command", "•  /luminatest 命令");
        zh.add(PREFIX + "overview.where.button", "•  主菜单和暂停菜单里的「Lumina」按钮");
        zh.add(PREFIX + "overview.try", "试试看");
        zh.add(PREFIX + "overview.try.hint", "上面的卡片会响应悬停——这只是「card」主题的样式。");
        zh.add(PREFIX + "overview.try.text", "左侧是各个板块：每个展示库的一部分功能。");
        zh.add(PREFIX + "overview.language.auto", "跟随游戏");
        zh.add(PREFIX + "layout.centered", "居中（StackLayout）");
        zh.add(PREFIX + "layout.header", "页头");
        zh.add(PREFIX + "layout.menu", "菜单");
        zh.add(PREFIX + "layout.content", "内容（grow）");
        zh.add(PREFIX + "layout.side", "侧栏");
        zh.add(PREFIX + "layout.footer", "页脚");
        zh.add(PREFIX + "layout.justify.hint", "沿主轴分配空间");
        zh.add(PREFIX + "layout.grow.hint", "剩余空间按 1 : 2 : 3 分配");
        zh.add(PREFIX + "layout.align.hint", "沿交叉轴对齐");
        zh.add(PREFIX + "layout.layers", "图层与绝对定位");
        zh.add(PREFIX + "layout.nested", "嵌套布局");
        zh.add(PREFIX + "layout.nested.hint", "用行和列搭出的经典页面结构");
        zh.add(PREFIX + "style.pill", "胶囊");
        zh.add(PREFIX + "style.mixed", "混合");
        zh.add(PREFIX + "style.none", "无");
        zh.add(PREFIX + "style.small", "小");
        zh.add(PREFIX + "style.large", "大");
        zh.add(PREFIX + "style.glow", "辉光");
        zh.add(PREFIX + "style.hard", "硬");
        zh.add(PREFIX + "style.solid", "实心");
        zh.add(PREFIX + "style.vertical", "垂直");
        zh.add(PREFIX + "style.horizontal", "水平");
        zh.add(PREFIX + "style.fade", "渐隐至透明");
        zh.add(PREFIX + "style.border", "描边");
        zh.add(PREFIX + "style.hover", "悬停");
        zh.add(PREFIX + "style.press", "按下");
        zh.add(PREFIX + "style.color", "颜色");
        zh.add(PREFIX + "style.accent", "强调色：");
        zh.add(PREFIX + "style.radii", "圆角");
        zh.add(PREFIX + "style.radii.hint", "每个角都可以有自己的半径");
        zh.add(PREFIX + "style.shadows", "阴影");
        zh.add(PREFIX + "style.shadows.hint", "柔和阴影由着色器绘制，无需贴图");
        zh.add(PREFIX + "style.states", "状态与过渡");
        zh.add(PREFIX + "style.states.hint", "针对悬停/按下的样式变体，带平滑过渡");
        zh.add(PREFIX + "style.theme", "主题");
        zh.add(PREFIX + "style.theme.hint", "即时切换主题：样式平滑过渡");
        zh.add(PREFIX + "style.inherited", "继承的强调色");
        zh.add(PREFIX + "style.inherited.hint", "ACCENT_COLOR 设在根节点上，被所有控件继承");
        zh.add(PREFIX + "style.fills", "填充与描边");
        zh.add(PREFIX + "anim.run", "运行");
        zh.add(PREFIX + "anim.springs.tip", "弹簧可以在中途改变目标——按两次试试");
        zh.add(PREFIX + "anim.morph.label", "带过渡的样式");
        zh.add(PREFIX + "anim.morph.button", "更改");
        zh.add(PREFIX + "anim.easing", "缓动函数");
        zh.add(PREFIX + "anim.easing.hint", "相同时长——不同的运动质感");
        zh.add(PREFIX + "anim.springs", "弹簧");
        zh.add(PREFIX + "anim.springs.hint", "物理：用刚度和阻尼代替时长");
        zh.add(PREFIX + "anim.morph", "影响布局的样式过渡");
        zh.add(PREFIX + "anim.morph.hint", "内边距参与动画，相邻元素平滑移动");
        zh.add(PREFIX + "anim.endless", "无限动画");
        zh.add(PREFIX + "anim.endless.hint", "根动画器中的自定义 Animation；关闭时自动停止");
        zh.add(PREFIX + "anim.progress", "平滑进度");
        zh.add(PREFIX + "anim.idle", "没有运动时动画器是空的");
        zh.add(PREFIX + "input.click", "点击");
        zh.add(PREFIX + "input.reset", "重置");
        zh.add(PREFIX + "input.pressed", "已按下：%s");
        zh.add(PREFIX + "input.first", "第一个");
        zh.add(PREFIX + "input.second", "第二个");
        zh.add(PREFIX + "input.third", "第三个");
        zh.add(PREFIX + "input.clicks", "点击次数");
        zh.add(PREFIX + "input.drag", "拖拽");
        zh.add(PREFIX + "input.drag.hint", "指针捕获：DRAG 事件交给被按下的元素");
        zh.add(PREFIX + "input.focus", "焦点与键盘");
        zh.add(PREFIX + "input.focus.hint", "Tab / Shift+Tab 移动焦点，Enter 或空格按下按钮");
        zh.add(PREFIX + "input.log", "事件日志");
        zh.add(PREFIX + "input.log.hint", "捕获（父级）先于冒泡（目标）触发");
        zh.add(PREFIX + "input.drag.handle", "拖我");
        zh.add(PREFIX + "input.zone", "悬停、点击、滚动滚轮");
        zh.add(PREFIX + "input.log.capture", "capture  click  （父级）");
        zh.add(PREFIX + "input.log.press", "press    按钮 %s");
        zh.add(PREFIX + "input.log.release", "release  按钮 %s");
        zh.add(PREFIX + "input.log.bubble", "bubble   click  （目标）");
        zh.add(PREFIX + "input.log.scroll.up", "scroll   向上");
        zh.add(PREFIX + "input.log.scroll.down", "scroll   向下");
        zh.add(PREFIX + "input.key.prompt", "按任意键");
        zh.add(PREFIX + "input.key.code", "按键：代码 %s");
        zh.add(PREFIX + "data.volume", "音量：%s%%");
        zh.add(PREFIX + "data.action", "操作");
        zh.add(PREFIX + "data.on", "已启用");
        zh.add(PREFIX + "data.off", "已禁用");
        zh.add(PREFIX + "data.add", "添加任务");
        zh.add(PREFIX + "data.tasks", "任务：%s");
        zh.add(PREFIX + "data.task", "任务 #%s");
        zh.add(PREFIX + "data.binding", "信号绑定");
        zh.add(PREFIX + "data.binding.hint", "滑块、文本和进度条读取同一个 Signal");
        zh.add(PREFIX + "data.computed", "计算值");
        zh.add(PREFIX + "data.computed.hint", "Computed 会自己找出依赖的信号");
        zh.add(PREFIX + "data.list", "动态列表");
        zh.add(PREFIX + "data.list.hint", "元素会被即时添加和删除");
        zh.add(PREFIX + "data.state", "控件状态");
        zh.add(PREFIX + "perf.row", "大列表的一行");
        zh.add(PREFIX + "perf.frame", "帧时间");
        zh.add(PREFIX + "perf.frame.hint", "在展示界面的实际渲染中测量");
        zh.add(PREFIX + "perf.grid", "动画网格");
        zh.add(PREFIX + "perf.grid.hint", "每帧有 %s 个图形改变尺寸和颜色");
        zh.add(PREFIX + "perf.rounded", "圆角（SDF 着色器）；关闭——矩形一次批量绘制");
        zh.add(PREFIX + "perf.list", "大列表");
        zh.add(PREFIX + "perf.list.hint", "%s 行：布局已缓存，不可见的行会被跳过");
        zh.add(PREFIX + "perf.meter.empty", "帧：—");
        zh.add(PREFIX + "perf.meter", "帧：%s 毫秒  •  ~%s FPS");
    }

    private static void t(String key, String english, String russian) {
        en.add(PREFIX + key, english);
        ru.add(PREFIX + key, russian);
    }
}
