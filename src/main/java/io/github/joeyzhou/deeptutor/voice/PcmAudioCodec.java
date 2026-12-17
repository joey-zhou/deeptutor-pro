package io.github.joeyzhou.deeptutor.voice;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 16kHz 单声道 16-bit PCM 与 WAV 编解码工具，提供带预录与上限保护的单轮语音缓冲。
 */
public final class PcmAudioCodec {

    public static final int SAMPLE_RATE = 16_000;
    public static final int CHANNELS = 1;
    public static final int BITS_PER_SAMPLE = 16;
    public static final int BYTES_PER_MS = SAMPLE_RATE * CHANNELS * (BITS_PER_SAMPLE / 8) / 1000;
    /** 单轮最长缓冲 30 秒 PCM，防止异常推流导致内存无限增长。 */
    public static final int MAX_UTTERANCE_BYTES = 30 * 1000 * BYTES_PER_MS;
    private static final int PRE_ROLL_FRAMES = 4;

    private PcmAudioCodec() {
    }

    public static long durationMs(int pcmByteLength) {
        if (pcmByteLength <= 0) {
            return 0L;
        }
        return pcmByteLength / (long) BYTES_PER_MS;
    }

    /**
     * 为 16-bit 小端单声道 PCM 封装标准 44 字节 RIFF/WAVE 头，供 OpenAI 兼容 ASR 接口直接转写。
     */
    public static byte[] wrapPcm16AsWav(byte[] pcm16Le, int sampleRate) {
        byte[] data = pcm16Le == null ? new byte[0] : pcm16Le;
        int rate = sampleRate > 0 ? sampleRate : SAMPLE_RATE;
        int byteRate = rate * CHANNELS * (BITS_PER_SAMPLE / 8);
        int blockAlign = CHANNELS * (BITS_PER_SAMPLE / 8);
        int dataSize = data.length;
        int chunkSize = 36 + dataSize;

        ByteBuffer buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(chunkSize);
        buf.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(16);
        buf.putShort((short) 1);
        buf.putShort((short) CHANNELS);
        buf.putInt(rate);
        buf.putInt(byteRate);
        buf.putShort((short) blockAlign);
        buf.putShort((short) BITS_PER_SAMPLE);
        buf.put("data".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(dataSize);
        buf.put(data);
        return buf.array();
    }

    /**
     * 会话级有界语音缓冲：开口前保留少量预录帧避免吞掉首字声母，开口后按上限累存直至判停取出。
     */
    public static final class UtteranceBuffer {
        private final int maxBytes;
        private final Deque<byte[]> preRoll = new ArrayDeque<>(PRE_ROLL_FRAMES);
        private final ByteArrayOutputStream active = new ByteArrayOutputStream();
        private boolean capturing;

        public UtteranceBuffer() {
            this(MAX_UTTERANCE_BYTES);
        }

        public UtteranceBuffer(int maxBytes) {
            this.maxBytes = Math.max(BYTES_PER_MS * 100, maxBytes);
        }

        public synchronized void appendFrame(byte[] pcm, boolean speechActive) {
            if (pcm == null || pcm.length == 0) {
                return;
            }
            if (!capturing) {
                if (!speechActive) {
                    if (preRoll.size() >= PRE_ROLL_FRAMES) {
                        preRoll.pollFirst();
                    }
                    preRoll.offerLast(pcm.clone());
                    return;
                }
                capturing = true;
                while (!preRoll.isEmpty()) {
                    writeBounded(preRoll.pollFirst());
                }
            }
            writeBounded(pcm);
        }

        public synchronized byte[] drainAndReset() {
            byte[] out = active.toByteArray();
            active.reset();
            preRoll.clear();
            capturing = false;
            return out;
        }

        public synchronized void clear() {
            active.reset();
            preRoll.clear();
            capturing = false;
        }

        public synchronized int sizeBytes() {
            return active.size();
        }

        private void writeBounded(byte[] chunk) {
            int remaining = maxBytes - active.size();
            if (remaining <= 0) {
                return;
            }
            int toWrite = Math.min(remaining, chunk.length);
            active.write(chunk, 0, toWrite);
        }
    }
}
