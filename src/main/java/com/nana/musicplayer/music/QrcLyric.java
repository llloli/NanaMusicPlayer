package com.nana.musicplayer.music;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析后的逐字歌词数据（QQ 音乐 QRC），带行级时间戳的 LRC 兜底。
 *
 * <p>QRC 行形如 {@code [startMs,durationMs]word(offsetMs,durationMs)...}。
 * 偏移量是相对歌曲开头的绝对时间，这正是卡拉 OK 高亮所需要的。
 * 不使用花括号/尖括号，纯文本由各词拼接而成（空格表现为零时长词，因此会保留）。</p>
 *
 * <p>当来源没有带时间戳的 QRC 行时（接口有时会回退到 LRC），会把
 * {@code [mm:ss.xx]text} 解析为行级歌词；每行生成一个跨越其时间窗口的合成词，
 * 因此即使 LRC 没有逐字时间戳，渐变/逐字进度仍能线性推进。</p>
 *
 * <p>开头的标题/歌手行、制作/版权行、段落标题以及开头的 {@code 【文案】} 旁白块都会保留在
 * {@link #lines()} 中，但 {@link #bodyStartIndex()} 标出第一句真正演唱的歌词。
 * HUD 因此可以快进这些前奏/非正文行，而不是直接把它们跳过。制作信息识别是启发式的
 * （没有可依赖的元数据标记）。</p>
 */
public final class QrcLyric {

    /** 行内一个带时间的词。 */
    public record Word(String text, long offsetMs, long durationMs) {
    }

    /** 一行歌词。 */
    public record Line(long startMs, long durationMs, String text, List<Word> words) {
    }

    private static final Pattern LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.*)$");
    private static final Pattern WORD = Pattern.compile("([^(]*)\\((\\d+),(\\d+)\\)");
    private static final Pattern LRC_TIME =
            Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern META = Pattern.compile("\\[(ti|ar):([^\\]]*)]");

    /**
     * 中文、日文、韩文的制作角色名称。一行中第一个冒号之前的文本包含这些角色名时，
     * 该行会被判定为制作信息行。这些词表需与 QQ 音乐歌词提供方使用的标签保持同步。
     */
    private static final String[] CN_ROLE_WORDS = {
            "作词", "作詞", "作曲", "作編曲", "作编曲", "编曲", "編曲", "作词人", "作詞人",
            "作曲人", "詞曲", "词曲", "词/曲", "词／曲", "词&曲", "詞/曲", "词曲作者",
            "词作者", "曲作者", "制作人", "製作人", "制作", "製作", "監製", "监制",
            "原唱", "演唱", "歌手", "专辑", "專輯", "唱片", "歌曲", "和声", "和聲",
            "合声", "伴唱", "配唱", "人声", "人聲", "录音", "錄音", "混音", "母带",
            "母帶", "后期", "後期", "吉他", "贝斯", "貝斯", "鼓", "键盘", "鍵盤",
            "钢琴", "鋼琴", "合成器", "弦乐", "弦樂", "管弦", "乐团", "樂團", "乐队",
            "樂隊", "小提琴", "大提琴", "中提琴", "低音提琴", "笛", "箫", "簫", "长号",
            "二胡", "琵琶", "古筝", "古箏", "萨克斯", "薩克斯", "打击乐", "打擊樂",
            "口风琴", "口風琴", "长笛", "長笛", "手风琴", "手風琴", "管乐", "管樂",
            "编写", "編寫", "编程", "編程", "人声设计", "乐手", "樂手", "监督", "監督",
            "艺术监制", "藝術監製", "出品", "发行", "發行", "版权", "版權", "企划", "企劃",
            "策划", "策劃", "统筹", "統籌", "宣传", "宣傳", "宣发", "宣發", "推广", "推廣",
            "平面设计", "平面設計", "封面设计", "封面設計", "视觉设计", "視覺設計", "设计", "設計",
            "插画", "插畫", "摄影", "攝影", "影像", "导演", "導演", "后期制作", "後期製作",
            "文件", "母带工程", "母帶工程", "母带制作", "母帶製作", "录音棚", "錄音棚", "录音室",
            "錄音室", "录音师", "錄音師", "录音监督", "錄音監督", "助理", "项目", "項目",
            "厂牌", "廠牌", "原曲", "配器", "合音", "粉丝合音团", "编辑", "編輯", "指揮",
            "指挥", "美工", "顾问", "顧問", "声乐", "聲樂", "指导", "指導", "主唱",
            "乐器", "樂器", "谱务", "譜務", "封面", "题字", "題字", "视频", "視頻",
            "特别鸣谢", "特別鳴謝", "鸣谢", "鳴謝", "感谢", "感謝", "协力", "協力", "协助",
            "協助", "总监", "總監", "总策划", "總策劃", "发行人", "發行人", "乐谱", "樂譜",
            "制谱", "製譜", "翻译", "翻譯", "校对", "校對", "审校", "審校", "主办", "主辦",
            "承办", "承辦", "协办", "協辦", "修音", "音频", "音頻", "修对", "修對",
            "艺统", "藝統", "原著", "题记", "題記", "念白", "旁白", "独白", "口白",
            "画师", "畫師", "制作总监", "製作總監", "版权所属", "版權所有",
            "分轨", "分軌", "混贴", "混貼",
            "作詞家", "作曲家", "編曲家", "演奏", "ボーカル",
            "コーラス", "ミックス", "マスタリング", "レコーディング", "プロデューサー", "ディレクター",
            "アレンジ", "キーボード", "ドラム", "ベース", "ギター", "ストリングス", "オーケストラ",
            "録音", "音楽", "작사", "작곡", "편곡", "보컬", "프로듀서", "엔지니어", "믹싱",
            "마스터링", "녹음", "코러스", "기타", "베이스", "드럼", "피아노", "편집",
            "감독", "기획", "제작", "발매", "유통", "저작권", "和音", "编舞", "舞团", "英文", "填词",
            "长号", "联合", "短视频", "童声", "小号",
    };

    /** 英文制作角色名称（按整词匹配，不区分大小写）。 */
    private static final String[] EN_ROLE_WORDS = {
            "lyricist", "lyrics", "lyric", "composer", "composers", "composed", "composition",
            "arranger", "arrangers", "arranged", "arrangement", "producer", "producers", "produced",
            "production", "written", "writer", "words", "music", "vocal", "vocals", "vocalist",
            "singer", "rapper", "backing", "choir", "choirs", "harmony", "harmonic", "voicing",
            "conductor", "guitar", "bass", "drum", "drums", "piano", "keyboard", "keyboards",
            "synth", "synthesizer", "strings", "orchestra", "orchestras", "violin", "viola",
            "cello", "flute", "saxophone", "trumpet", "trombone", "percussion", "instrument", "solo",
            "engineer", "engineered", "engineering", "studio", "recording", "recorded", "recordist",
            "mix", "mixing", "mixed", "master", "mastering", "mastered", "executive", "supervisor",
            "supervising", "assistant", "design", "designer", "artwork", "illustration",
            "illustrator", "cover", "photo", "photography", "photographer", "director", "direction",
            "marketing", "promotion", "publicity", "project", "coordinator", "coordination",
            "management", "manager", "label", "distribution", "publishing", "publisher",
            "published", "copyright", "licensed", "license", "authorization", "score", "scoring",
            "lettering", "typography", "calligraphy", "video", "mv", "pv", "visual", "soundtrack",
            "theme", "album", "planning", "harp", "organ", "accordion", "mandolin", "banjo",
            "ukulele", "sitar", "tabla", "pipa", "erhu", "dadi", "harpsichord", "guzheng",
            "yangqin", "suona", "hulusi", "xiao", "dizi", "clarinet", "oboe", "bassoon", "horn",
            "tuba", "euphonium", "timpani", "performer", "performed", "performance", "original",
            "originally", "thanks", "thank", "audio", "sound", "musician", "featuring", "feat",
            "op", "sp", "program", "pgm", "bandleader",
    };

    private static final Pattern CN_CREDIT = Pattern.compile("(?:" + alternation(CN_ROLE_WORDS) + ")");
    private static final Pattern EN_CREDIT = Pattern.compile(
            "(?i)(?<![a-z])(?:" + alternation(EN_ROLE_WORDS) + ")(?![a-z])");
    /** 单字角色标签，例如 {@code 词：} / {@code 词 Lyricist：}。 */
    private static final Pattern SINGLE_CN_ROLE =
            Pattern.compile("^\\s*(?:词|詞|曲|编|編)(?:\\s+[A-Za-z]|\\s*$)");
    /** 不带冒号的英文制作信息，例如 {@code Produced by ...}。 */
    private static final Pattern CREDIT_BY = Pattern.compile(
            "(?i)^\\s*(?:lyrics?|lyricist|composed?|composer|arranged?|arranger|produced?|producer|written|"
                    + "mixed?|recorded?|mastered?|performed?|engineered?|music|words)\\b.*\\bby\\b");
    private static final Pattern LEGAL_CREDIT = Pattern.compile(
            "未经.*(?:翻唱|翻录|翻錄|使用)|all rights reserved|unauthori[sz]ed|do not (?:reproduce|copy)|^[©℗]",
            Pattern.CASE_INSENSITIVE);
    /** 开头的专辑/项目宣传题头，例如“酷狗国潮音乐企划「…」”。 */
    private static final Pattern PROMO_CREDIT = Pattern.compile("企划|企劃");
    private static final Pattern NARRATION_HEADING = Pattern.compile(
            "文案|念白|旁白|独白|口白|朗诵|诗朗诵|narration|spoken word", Pattern.CASE_INSENSITIVE);

    private final List<Line> lines;
    /** 第一句真正演唱的歌词的索引；未找到时为 {@code lines.size()}。 */
    private final int bodyStartIndex;

    private QrcLyric(List<Line> lines, int bodyStartIndex) {
        this.lines = lines;
        this.bodyStartIndex = bodyStartIndex;
    }

    public List<Line> lines() {
        return lines;
    }

    public int bodyStartIndex() {
        return bodyStartIndex;
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    /** 解析 QRC/LRC 文本（格式错误的行会被跳过）。 */
    public static QrcLyric parse(String qrc) {
        return parse(qrc, "", "");
    }

    /**
     * 解析 QRC/LRC 文本，并标出真正开始演唱的位置。非正文行仍会保留在
     * {@link #lines()} 中，只是通过 {@link #bodyStartIndex()} 标记正文起点。
     *
     * @param title  曲库中的歌曲标题，用于识别开头的标题行
     * @param artist 曲库中的歌手名，用于识别开头的标题行
     */
    public static QrcLyric parse(String qrc, String title, String artist) {
        List<Line> parsed = new ArrayList<>();
        if (qrc == null || qrc.isBlank()) {
            return new QrcLyric(parsed, 0);
        }
        parseQrcLines(qrc, parsed);
        if (parsed.isEmpty()) {
            parseLrcLines(qrc, parsed);
        }
        if (parsed.isEmpty()) {
            return new QrcLyric(parsed, 0);
        }
        parsed.sort(Comparator.comparingLong(Line::startMs));

        List<String> titles = new ArrayList<>();
        List<String> artists = new ArrayList<>();
        Matcher meta = META.matcher(qrc);
        while (meta.find()) {
            String value = normalize(meta.group(2));
            if (value.isEmpty()) {
                continue;
            }
            if ("ti".equals(meta.group(1))) {
                addIfAbsent(titles, value);
            } else {
                addIfAbsent(artists, value);
            }
        }
        String normalizedTitle = normalize(title);
        if (!normalizedTitle.isEmpty()) {
            addIfAbsent(titles, normalizedTitle);
        }
        String normalizedArtist = normalize(artist);
        if (!normalizedArtist.isEmpty()) {
            addIfAbsent(artists, normalizedArtist);
        }

        int start = bodyStart(parsed, titles, artists);
        return new QrcLyric(List.copyOf(parsed), start);
    }

    private static void parseQrcLines(String qrc, List<Line> out) {
        for (String raw : qrc.split("\n")) {
            String line = raw.trim();
            Matcher lineMatcher = LINE.matcher(line);
            if (!lineMatcher.matches()) {
                continue;   // 元数据，例如 [ti:...] / [ar:...]
            }
            long start;
            long duration;
            try {
                start = Long.parseLong(lineMatcher.group(1));
                duration = Long.parseLong(lineMatcher.group(2));
            } catch (NumberFormatException ignored) {
                continue;
            }
            List<Word> words = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            Matcher wordMatcher = WORD.matcher(lineMatcher.group(3));
            while (wordMatcher.find()) {
                String wordText = wordMatcher.group(1);
                if (wordText.isEmpty()) {
                    continue;
                }
                long offset = Long.parseLong(wordMatcher.group(2));
                long wordDuration = Long.parseLong(wordMatcher.group(3));
                words.add(new Word(wordText, offset, wordDuration));
                text.append(wordText);
            }
            if (!text.isEmpty()) {
                out.add(new Line(start, duration, text.toString(), List.copyOf(words)));
            }
        }
    }

    /**
     * QQ 音乐返回 LRC 而不是 QRC 时使用的行级兜底解析。LRC 没有逐字时间戳，
     * 因此每行会生成一个跨越到下一个带时间 LRC 条目的合成词。
     * 这样该行的渐变/逐字进度会持续前进，而不是刚出现就被标记为全部唱完。
     */
    private static void parseLrcLines(String lrc, List<Line> out) {
        List<LrcEntry> entries = new ArrayList<>();
        for (String raw : lrc.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            List<Long> starts = new ArrayList<>();
            int position = 0;
            while (position < line.length()) {
                Matcher tag = LRC_TIME.matcher(line);
                tag.region(position, line.length());
                if (!tag.lookingAt()) {
                    break;
                }
                starts.add(lrcTimeMillis(tag));
                position = tag.end();
                while (position < line.length() && Character.isWhitespace(line.charAt(position))) {
                    position++;
                }
            }
            if (starts.isEmpty()) {
                continue;
            }
            String text = line.substring(position).trim();
            // 保留带时间的空行，作为上一行的结束边界。
            for (long start : starts) {
                entries.add(new LrcEntry(start, text));
            }
        }
        if (entries.isEmpty()) {
            return;
        }
        entries.sort(Comparator.comparingLong(LrcEntry::startMs));
        for (int i = 0; i < entries.size(); i++) {
            LrcEntry entry = entries.get(i);
            if (entry.text().isEmpty()) {
                continue;
            }
            long nextStart = -1L;
            for (int j = i + 1; j < entries.size(); j++) {
                long candidate = entries.get(j).startMs();
                if (candidate > entry.startMs()) {
                    nextStart = candidate;
                    break;
                }
            }
            long duration;
            if (nextStart > entry.startMs()) {
                duration = nextStart - entry.startMs();
            } else {
                // 最后一行后面没有时间戳；按文本长度估算时长。
                duration = Math.max(1_000L, Math.min(8_000L, entry.text().length() * 180L));
            }
            out.add(new Line(entry.startMs(), duration, entry.text(),
                    List.of(new Word(entry.text(), entry.startMs(), duration))));
        }
    }

    /** LRC 兜底解析得到的原始带时间行；文本为空的条目用作时间区间边界。 */
    private record LrcEntry(long startMs, String text) {
    }

    private static long lrcTimeMillis(Matcher tag) {
        long minutes = Long.parseLong(tag.group(1));
        long seconds = Long.parseLong(tag.group(2));
        String fraction = tag.group(3);
        long millis = 0L;
        if (fraction != null) {
            millis = Long.parseLong((fraction + "000").substring(0, 3));
        }
        return minutes * 60_000L + seconds * 1000L + millis;
    }

    private static int bodyStart(List<Line> lines, List<String> titles, List<String> artists) {
        int start = 0;

        // 开头的 "title - artist" 行（通常呼应 [ti:]/[ar:] 元数据）。
        while (start < lines.size()) {
            String text = lines.get(start).text();
            String normalized = normalize(text);
            boolean titleMatch = containsAny(normalized, titles);
            boolean artistMatch = containsAny(normalized, artists);
            boolean nextCredit = start + 1 < lines.size()
                    && isCreditLine(lines.get(start + 1).text());
            boolean nextTitleish = start + 1 < lines.size()
                    && isTitleish(lines.get(start + 1).text(), titles, artists);
            boolean titleLine = (titleMatch && artistMatch)
                    || ((titleMatch || artistMatch) && (nextCredit || nextTitleish))
                    || (start == 0 && nextCredit && text.indexOf('-') >= 0);
            if (!titleLine) {
                break;
            }
            start++;
        }

        // 紧跟标题之后的连续制作/版权行。
        while (start < lines.size() && isCreditLine(lines.get(start).text())) {
            start++;
        }

        // 开头的段落标题以及开头的【文案】旁白块。
        boolean narration = false;
        while (start < lines.size()) {
            String text = lines.get(start).text().trim();
            boolean heading = isSectionHeading(text);
            if (narration) {
                if (heading) {
                    narration = false;
                }
                start++;
                continue;
            }
            if (heading) {
                if (NARRATION_HEADING.matcher(text).find()) {
                    narration = true;
                }
                start++;
                continue;
            }
            // 制作名单之后偶尔会有一行带引号/书名号的专辑题头或题记（例如
            // “「系列名」Vol.7 歌名” 或 “题记……歌名。”），它仍然不是唱词。
            if (start > 0 && isTitleBanner(text, titles)) {
                start++;
                continue;
            }
            if (isSpeakerLabel(text)) {
                start++;
                continue;
            }
            break;
        }
        return start;
    }

    /** 开头带引号的专辑题头或题记，且其中包含歌名。 */
    private static boolean isTitleBanner(String text, List<String> titles) {
        if (text.isEmpty() || titles.isEmpty()) {
            return false;
        }
        char first = text.charAt(0);
        if (first != '「' && first != '『' && first != '“' && first != '‘'
                && first != '"' && first != '\'') {
            return false;
        }
        return containsAny(normalize(text), titles);
    }

    private static boolean isTitleish(String text, List<String> titles, List<String> artists) {
        String normalized = normalize(text);
        return containsAny(normalized, titles) || containsAny(normalized, artists);
    }

    private static boolean containsAny(String text, List<String> candidates) {
        for (String candidate : candidates) {
            if (!candidate.isEmpty() && text.contains(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCreditLine(String text) {
        if (text == null) {
            return false;
        }
        String line = text.trim();
        if (line.isEmpty()) {
            return false;
        }
        if (LEGAL_CREDIT.matcher(line).find() || CREDIT_BY.matcher(line).find()
                || PROMO_CREDIT.matcher(line).find()) {
            return true;
        }
        int colon = firstColon(line);
        if (colon < 0) {
            return false;
        }
        String label = line.substring(0, colon).trim();
        if (label.isEmpty()) {
            return false;
        }
        return SINGLE_CN_ROLE.matcher(label).find()
                || CN_CREDIT.matcher(label).find()
                || EN_CREDIT.matcher(label).find();
    }

    private static int firstColon(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ':' || c == '：') {
                return i;
            }
        }
        return -1;
    }

    private static boolean isSectionHeading(String text) {
        return text.length() > 2
                && ((text.startsWith("【") && text.endsWith("】"))
                || (text.startsWith("[") && text.endsWith("]"))
                || (text.startsWith("「") && text.endsWith("」")));
    }

    /** 仅用于标明下一位演唱者/角色的行，例如 {@code 不才：}。 */
    private static boolean isSpeakerLabel(String text) {
        if (text.length() < 2) {
            return false;
        }
        char last = text.charAt(text.length() - 1);
        if (last != ':' && last != '：') {
            return false;
        }
        return firstColon(text) == text.length() - 1;
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder normalized = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                normalized.append(Character.toLowerCase(c));
            }
        }
        return normalized.toString();
    }

    private static void addIfAbsent(List<String> values, String value) {
        if (!values.contains(value)) {
            values.add(value);
        }
    }

    private static String alternation(String... words) {
        StringBuilder pattern = new StringBuilder();
        for (String word : words) {
            if (pattern.length() > 0) {
                pattern.append('|');
            }
            pattern.append(Pattern.quote(word));
        }
        return pattern.toString();
    }

    /** {@code positionMs} 处正在播放的歌词行索引；第一行之前返回 {@code -1}。 */
    public int lineIndexAt(long positionMs) {
        int index = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startMs() <= positionMs) {
                index = i;
            } else {
                break;
            }
        }
        return index;
    }
}
