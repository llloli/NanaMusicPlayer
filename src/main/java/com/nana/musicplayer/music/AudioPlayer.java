package com.nana.musicplayer.music;

import com.nana.musicplayer.NanaMusicPlayer;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.SourceDataLine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 通过 Java Sound 播放本地音频文件（MP3/FLAC 使用内置解码器，WAV 等其他格式由 Java Sound 原生支持）。
 *
 * <p>播放运行在守护线程上。Seek 在该线程<em>内部</em>处理
 * （总是重新打开音频流并解码丢弃到目标位置），因此文件句柄不会在两个流之间共享，
 * 渲染线程也不会阻塞。</p>
 */
public final class AudioPlayer {
    private static final int BUFFER_SIZE = 8192;

    private final Object lock = new Object();
    /** 串行化启动/停止状态变更；旧线程的 join 在专用启动线程上进行，不阻塞调用方。 */
    private final Object lifecycleLock = new Object();
    private final ExecutorService starter = Executors.newSingleThreadExecutor(runnable -> {
        Thread startThread = new Thread(runnable, "NanaMusic-Start");
        startThread.setDaemon(true);
        return startThread;
    });

    private volatile boolean paused;
    /** 当前打开的音频 Line（用于暂停时立即停止输出）。 */
    private volatile javax.sound.sampled.SourceDataLine activeLine;
    private volatile boolean stopped = true;
    private volatile float volume = 1.0f;
    private volatile float positionSeconds;
    private volatile float durationSeconds;
    private volatile float pendingSeek = -1f;
    private volatile boolean seeking;
    /** 曲目自然播放结束时在播放线程上调用。 */
    private volatile Runnable onFinished;

    private SourceDataLine line;
    private AudioInputStream stream;
    private volatile Thread thread;
    private volatile Path currentFile;
    /** 每次 start/stop 递增；旧播放线程用它判断自己是否已经被取代。 */
    private volatile long playGeneration;

    /** 加载并开始播放指定的本地音频文件。 */
    public void play(Path file) {
        play(file, 0f);
    }

    /**
     * @param durationHint 兜底时长（秒）；当解码流未提供帧数时使用（MP3 常见）
     */
    public void play(Path file, float durationHint) {
        play(file, durationHint, null);
    }

    /**
     * @param onError 在音频线程实际打开/解码/输出失败且这次播放没有被新的播放请求替换时回调；
     *                用于区分“下载完成”与“真正能出声”并通知 UI。
     */
    public boolean play(Path file, float durationHint, Consumer<Throwable> onError) {
        if (file == null || !Files.isRegularFile(file)) {
            if (onError != null) {
                onError.accept(new IllegalStateException("Audio file unavailable: " + file));
            }
            return false;
        }
        startAt(file, 0f, durationHint, onError);
        return true;
    }

    private void startAt(Path file, float startSeconds, float durationHint,
                         Consumer<Throwable> onError) {
        long generation;
        synchronized (lifecycleLock) {
            generation = ++playGeneration;
            stopInternal();
            currentFile = file;
            // 请求已经接受，保持和旧实现一致：播放器栏立即显示为播放状态；
            // 真正打开音频流仍由后台启动线程完成。
            stopped = false;
        }
        // 只提交启动任务；等待旧线程退出由 NanaMusic-Start 线程完成，避免卡住渲染线程。
        starter.execute(() -> startPlaybackThread(
                generation, file, startSeconds, durationHint, onError));
    }

    private void startPlaybackThread(long generation, Path file, float startSeconds,
                                     float durationHint, Consumer<Throwable> onError) {
        Thread previous;
        synchronized (lifecycleLock) {
            if (generation != playGeneration) {
                return;
            }
            previous = thread;
        }
        if (previous != null && previous.isAlive() && previous != Thread.currentThread()) {
            try {
                previous.join(1500);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        synchronized (lifecycleLock) {
            if (generation != playGeneration) {
                return;
            }
            stopped = false;
            Thread playback = new Thread(
                    () -> runPlayback(file, startSeconds, durationHint, onError, generation),
                    "NanaMusic-Player");
            playback.setDaemon(true);
            // 播放优先级高于后台工作（下载、可播放性检查）。
            playback.setPriority(Thread.MAX_PRIORITY);
            thread = playback;
            playback.start();
        }
    }

    /** 旧线程在启动等待、建流、开 Line 和播放循环中都用代次判断是否已经被新请求取代。 */
    private boolean isCancelled(long generation) {
        return stopped || generation != playGeneration;
    }

    private void runPlayback(Path file, float startSeconds, float durationHint,
                             Consumer<Throwable> onError, long generation) {
        boolean finishedNaturally = false;
        SourceDataLine dataLine = null;
        AudioInputStream input = null;
        try {
            if (isCancelled(generation)) {
                return;
            }
            input = openStream(file);
            if (isCancelled(generation)) {
                return;
            }
            AudioFormat format = input.getFormat();
            float frameRate = format.getFrameRate();
            int frameSize = format.getFrameSize();

            long frames = input.getFrameLength();
            if (frames > 0) {
                durationSeconds = (float) (frames / frameRate);
            } else if (durationHint > 0.5f) {
                durationSeconds = durationHint;
            } else {
                durationSeconds = 0f;
            }

            if (isCancelled(generation)) {
                return;
            }
            if (startSeconds > 0.05f) {
                decodeSkip(input, alignToFrame((long) (startSeconds * frameRate * frameSize), frameSize));
            }
            if (isCancelled(generation)) {
                return;
            }
            positionSeconds = startSeconds;

            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            dataLine = (SourceDataLine) AudioSystem.getLine(info);
            dataLine.open(format, BUFFER_SIZE);
            dataLine.start();
            if (isCancelled(generation)) {
                return;
            }
            // 安装共享输出状态时和新播放请求串行化，避免已经被取代的线程晚到后
            // 覆盖新线程的 line / stream。
            synchronized (lifecycleLock) {
                if (isCancelled(generation)) {
                    return;
                }
                activeLine = dataLine;
                synchronized (lock) {
                    line = dataLine;
                    stream = input;
                }
            }
            applyVolume();

            byte[] buffer = new byte[BUFFER_SIZE];
            int zeroReads = 0;
            boolean restarted = false;
            while (!isCancelled(generation)) {
                float seekTarget = pendingSeek;
                if (isCancelled(generation)) {
                    break;
                }
                if (seekTarget >= 0f) {
                    pendingSeek = -1f;
                    seeking = true;
                    try {
                        // 总是重新打开：在 mp3spi 解码流上跳过会让 read() 返回 0（日志中见过），
                        // 从而提前结束播放。旧流先在同一线程上关闭，所以不需要加锁。
                        input.close();
                        input = openStream(file);
                        frameRate = input.getFormat().getFrameRate();
                        frameSize = input.getFormat().getFrameSize();
                        // mp3spi 的 skip() 会越过目标直接到流末尾，所以通过解码并丢弃
                        // 数据直到目标位置。
                        decodeSkip(input, alignToFrame((long) (seekTarget * frameRate * frameSize), frameSize));
                        if (isCancelled(generation)) {
                            return;
                        }
                        positionSeconds = seekTarget;
                        zeroReads = 0;
                        restarted = false;
                        synchronized (lifecycleLock) {
                            if (isCancelled(generation)) {
                                return;
                            }
                            synchronized (lock) {
                                stream = input;
                            }
                        }
                        if (seekTarget > durationSeconds && durationSeconds > 0.5f) {
                            durationSeconds = seekTarget;
                        }
                    } finally {
                        seeking = false;
                    }
                    continue;
                }

                int read = input.read(buffer);
                if (read < 0) {
                    // 提前 EOF（seek 后可能发生）：在当前播放位置重新打开一次，
                    // 而不是直接终止播放。
                    if (!restarted && durationSeconds > 0.5f
                            && positionSeconds < durationSeconds - 1.5f
                            && !isCancelled(generation)) {
                        restarted = true;
                        NanaMusicPlayer.LOGGER.info("[music] premature EOF at {}, resuming", positionSeconds);
                        input.close();
                        input = openStream(file);
                        frameRate = input.getFormat().getFrameRate();
                        frameSize = input.getFormat().getFrameSize();
                        decodeSkip(input, alignToFrame((long) (positionSeconds * frameRate * frameSize), frameSize));
                        if (isCancelled(generation)) {
                            return;
                        }
                        synchronized (lifecycleLock) {
                            if (isCancelled(generation)) {
                                return;
                            }
                            synchronized (lock) {
                                stream = input;
                            }
                        }
                        continue;
                    }
                    NanaMusicPlayer.LOGGER.info("[music] playback loop ended: read={} position={} cancelled={}",
                            read, positionSeconds, isCancelled(generation));
                    finishedNaturally = !isCancelled(generation);
                    break;
                }
                if (read == 0) {
                    // 解码器暂时没有数据（seek 后常见）；稍等片刻，
                    // 不要当成流结束。
                    if (++zeroReads > 200) {
                        NanaMusicPlayer.LOGGER.info("[music] playback stalled: position={}", positionSeconds);
                        break;
                    }
                    Thread.sleep(5);
                    continue;
                }
                zeroReads = 0;
                while (paused && !isCancelled(generation)) {
                    Thread.sleep(15);
                }
                if (isCancelled(generation)) {
                    break;
                }
                // Line 只接受整帧数据；seek 可能让解码器停在非帧边界上，
                // 因此裁掉末尾不足一帧的部分。
                int writeLength = frameSize > 0 ? read - (read % frameSize) : read;
                if (writeLength <= 0) {
                    continue;
                }
                dataLine.write(buffer, 0, writeLength);
                positionSeconds += (float) writeLength / (frameSize * frameRate);
            }
            if (!isCancelled(generation)) {
                dataLine.drain();
            }
        } catch (Throwable e) {
            // 始终记录日志：被新播放取代的运行也不能掩盖解码器/设备故障。
            // 使用 Throwable 也能捕获音频库抛出的 NoClassDefFoundError。
            NanaMusicMusicLog(file, e, isCancelled(generation));
            if (!isCancelled(generation) && onError != null) {
                try {
                    onError.accept(e);
                } catch (Throwable ignored) {
                }
            }
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (Exception ignored) {
                }
            }
            if (dataLine != null) {
                try {
                    dataLine.stop();
                    dataLine.close();
                } catch (Exception ignored) {
                }
            }
            synchronized (lock) {
                // 只在共享字段仍属于本次播放时清理；join 超时后旧线程不能清掉新线程的状态。
                if (line == dataLine) {
                    line = null;
                }
                if (stream == input) {
                    stream = null;
                }
                if (activeLine == dataLine) {
                    activeLine = null;
                }
            }
            if (finishedNaturally && !isCancelled(generation) && onFinished != null) {
                onFinished.run();
            }
        }
    }

    private static void NanaMusicLoggerLog(Path file, Exception e) {
        NanaMusicPlayer.LOGGER.warn("[music] playback failed: {}", file, e);
    }

    private static void NanaMusicMusicLog(Path file, Throwable e, boolean stopped) {
        NanaMusicPlayer.LOGGER.warn("[music] playback failed: {} (stopped={})", file, stopped, e);
    }

    /** 打开解码流，并转换为声卡可接受的 PCM 格式。 */
    private static AudioInputStream openStream(Path file) throws Exception {
        // 这里不要经过 AudioSystem：在带模组的类加载器中其 SPI 查找可能卡住或失败。
        // 改用内置的 reader 和 converter 解码。
        AudioInputStream raw = openDirect(file, null);
        AudioFormat base = raw.getFormat();
        // 先尝试 16 位，再尝试 24 位（FLAC 文件常为 24 位，
        // 此时 jflac 的转换器不会将其降混到 16 位）。
        for (int bits : new int[]{16, 24}) {
            int frameBytes = base.getChannels() * (bits / 8);
            AudioFormat pcm = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    base.getSampleRate(), bits, base.getChannels(),
                    frameBytes, base.getSampleRate(), false);
            AudioInputStream converted = null;
            if (converted == null) {
                converted = invokeConverter("org.jflac.sound.spi.FlacFormatConversionProvider", pcm, raw);
            }
            if (converted == null) {
                converted = invokeConverter("javazoom.spi.mpeg.sampled.convert.MpegFormatConversionProvider", pcm, raw);
            }
            if (converted != null) {
                if (bits == 24) {
                    // 声卡支持时优先使用原生 24 位，否则降采样
                    // （许多声卡不接受 24 位 Line）。
                    boolean supports24 = AudioSystem.isLineSupported(
                            new javax.sound.sampled.DataLine.Info(
                                    SourceDataLine.class, converted.getFormat()));
                    return supports24 ? converted : to16Bit(converted);
                }
                return converted;
            }
        }
        return raw;
    }

    /** 直接使用内置的 MP3/FLAC 解码器打开文件。 */
    private static AudioInputStream openDirect(Path file, Exception original) throws Exception {
        String name = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        // 解码器 jar 不属于模组自身的模块，所以通过能看到它们的类加载器加载，
        // 而不是直接引用这些类。
        if (name.endsWith(".flac")) {
            AudioInputStream opened = invokeReader("org.jflac.sound.spi.FlacAudioFileReader", file);
            if (opened != null) {
                return opened;
            }
        }
        if (name.endsWith(".mp3")) {
            AudioInputStream opened = invokeReader("javazoom.spi.mpeg.sampled.file.MpegAudioFileReader", file);
            if (opened != null) {
                return opened;
            }
        }
        return AudioSystem.getAudioInputStream(file.toFile());
    }

    /** 使用反射加载的 FormatConversionProvider 转换音频流。 */
    private static AudioInputStream invokeConverter(String className, AudioFormat pcm, AudioInputStream raw) {
        for (ClassLoader loader : new ClassLoader[]{
                Thread.currentThread().getContextClassLoader(),
                ClassLoader.getSystemClassLoader(),
                AudioPlayer.class.getClassLoader()}) {
            if (loader == null) {
                continue;
            }
            try {
                Class<?> providerClass = Class.forName(className, true, loader);
                Object provider = providerClass.getDeclaredConstructor().newInstance();
                boolean supported = (boolean) providerClass.getMethod(
                        "isConversionSupported", AudioFormat.class, AudioFormat.class)
                        .invoke(provider, pcm, raw.getFormat());
                if (!supported) {
                    continue;
                }
                Object stream = providerClass.getMethod(
                        "getAudioInputStream", AudioFormat.class, AudioInputStream.class)
                        .invoke(provider, pcm, raw);
                if (stream instanceof AudioInputStream audio) {
                    return audio;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 从任意可见的类加载器按类名实例化 AudioFileReader 并打开文件。 */
    private static AudioInputStream invokeReader(String className, Path file) {
        ClassLoader[] loaders = {
                Thread.currentThread().getContextClassLoader(),
                ClassLoader.getSystemClassLoader(),
                AudioPlayer.class.getClassLoader()
        };
        for (ClassLoader loader : loaders) {
            if (loader == null) {
                continue;
            }
            try {
                Class<?> readerClass = Class.forName(className, true, loader);
                Object reader = readerClass.getDeclaredConstructor().newInstance();
                Object stream = readerClass.getMethod("getAudioInputStream", java.io.File.class)
                        .invoke(reader, file.toFile());
                if (stream instanceof AudioInputStream audio) {
                    return audio;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 保留高两个字节，将 24 位 PCM 流降采样为 16 位。 */
    private static AudioInputStream to16Bit(AudioInputStream source) {
        AudioFormat src = source.getFormat();
        AudioFormat dst = new AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED, src.getSampleRate(), 16,
                src.getChannels(), src.getChannels() * 2, src.getSampleRate(), false);
        java.io.InputStream converter = new java.io.InputStream() {
            private final byte[] source16 = new byte[16384];
            private final byte[] out = new byte[16384];
            private int outPos;
            private int outLimit;

            @Override
            public int read() throws java.io.IOException {
                if (outPos >= outLimit && !fill()) {
                    return -1;
                }
                return out[outPos++] & 0xFF;
            }

            @Override
            public int read(byte[] target, int offset, int length) throws java.io.IOException {
                int total = 0;
                while (total < length) {
                    if (outPos >= outLimit && !fill()) {
                        break;
                    }
                    int chunk = Math.min(length - total, outLimit - outPos);
                    System.arraycopy(out, outPos, target, offset + total, chunk);
                    outPos += chunk;
                    total += chunk;
                }
                return total == 0 ? -1 : total;
            }

            private boolean fill() throws java.io.IOException {
                int read = source.read(source16, 0, source16.length);
                if (read <= 0) {
                    outPos = outLimit = 0;
                    return false;
                }
                int samples = read / 3;   // 24 位小端样本
                for (int i = 0; i < samples; i++) {
                    int in = i * 3;
                    out[i * 2] = source16[in + 1];
                    out[i * 2 + 1] = source16[in + 2];
                }
                outPos = 0;
                outLimit = samples * 2;
                return outLimit > 0;
            }
        };
        return new AudioInputStream(converter, dst, source.getFrameLength());
    }

    /** 将字节数向下对齐到整数个音频帧。 */
    private static long alignToFrame(long bytes, int frameSize) {
        return frameSize > 0 ? (bytes / frameSize) * frameSize : bytes;
    }

    /** 通过解码并丢弃数据来 seek；mp3spi 的 skip() 会越过目标直到 EOF。 */
    private static void decodeSkip(AudioInputStream input, long bytes) throws Exception {
        byte[] scratch = new byte[8192];
        long remaining = bytes;
        while (remaining > 0) {
            int n = input.read(scratch, 0, (int) Math.min(scratch.length, remaining));
            if (n < 0) {
                break;
            }
            remaining -= n;
        }
    }

    public void setOnFinished(Runnable callback) {
        this.onFinished = callback;
    }

    public void pause() {
        paused = true;
        // 立即停止 Line：否则其中已排队的音频在点击暂停后
        // 仍会继续播放一小段时间。
        var line = activeLine;
        if (line != null) {
            try {
                line.stop();
            } catch (Exception ignored) {
            }
        }
    }

    public void resume() {
        paused = false;
        var line = activeLine;
        if (line != null) {
            try {
                line.start();
            } catch (Exception ignored) {
            }
        }
    }

    public void togglePause() {
        if (paused) {
            resume();
        } else {
            pause();
        }
    }

    public void stop() {
        synchronized (lifecycleLock) {
            playGeneration++;
            stopInternal();
        }
    }

    private void stopInternal() {
        stopped = true;
        paused = false;
        pendingSeek = -1f;
        closeLine();
        positionSeconds = 0f;
    }

    private void closeLine() {
        synchronized (lock) {
            activeLine = null;
            if (line != null) {
                try {
                    line.stop();
                    line.close();
                } catch (Exception ignored) {
                }
                line = null;
            }
            if (stream != null) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                }
                stream = null;
            }
        }
    }

    /** 还有待处理或正在处理的 seek 请求时返回 true。 */
    public boolean isSeeking() {
        return pendingSeek >= 0f || seeking;
    }

    /** 跳到指定位置（秒）；由播放线程处理。 */
    public void seek(float seconds) {
        if (currentFile == null) {
            return;
        }
        // 与末尾保留一点余量，避免 seek 直接命中 EOF。
        pendingSeek = Math.max(0f, Math.min(Math.max(0f, durationSeconds - 0.5f), seconds));
    }

    public boolean isPlaying() {
        return !stopped && !paused;
    }

    public boolean isPaused() {
        return paused;
    }

    /** 当前播放位置（秒）。 */
    public float position() {
        return positionSeconds;
    }

    /** 总时长（秒）；解码器识别文件前为 0。 */
    public float duration() {
        return durationSeconds;
    }

    public void setVolume(float value) {
        this.volume = Math.max(0f, Math.min(1f, value));
        applyVolume();
    }

    public float volume() {
        return volume;
    }

    private void applyVolume() {
        SourceDataLine dataLine = line;
        if (dataLine == null) {
            return;
        }
        try {
            if (dataLine.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                FloatControl gain = (FloatControl) dataLine.getControl(FloatControl.Type.MASTER_GAIN);
                float db = volume <= 0.001f ? gain.getMinimum() : (float) (20.0 * Math.log10(volume));
                gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), db)));
            }
        } catch (Exception ignored) {
        }
    }
}
