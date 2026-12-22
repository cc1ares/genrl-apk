package com.xkisa.genrleditor;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class GenrlEditor {

    public static class SoundEntry {
        public int index;
        public int loopOffset;
        public int sampleRate;
        public int headroom;
        public byte[] pcmData;
        public boolean modified;

        public float getDurationSec() {
            if (sampleRate <= 0 || pcmData == null) return 0f;
            return (pcmData.length / 2f) / sampleRate;
        }
    }

    public static class BankEntry {
        public int lookupIndex;
        public int pakIndex;
        public int bankIndexInPak;
        public List<SoundEntry> sounds = new ArrayList<>();
    }

    public static class DecodedAudio {
        public byte[] pcmMono16;
        public int sampleRate;
    }

    private final List<byte[]> rawLookupRecords = new ArrayList<>();
    public final List<BankEntry> banks = new ArrayList<>();
    private int genrlPakIndex = -1;
    private File genrlFile;
    private File lkupFile;

    public void load(File pakFilesDat, File bankLkupDat, File genrl) throws IOException {
        this.genrlFile = genrl;
        this.lkupFile = bankLkupDat;
        rawLookupRecords.clear();
        banks.clear();

        byte[] pakBytes = readAll(pakFilesDat);
        int entrySize = 52;
        genrlPakIndex = -1;
        for (int i = 0; i + entrySize <= pakBytes.length; i += entrySize) {
            int len = 0;
            while (len < entrySize && pakBytes[i + len] != 0) len++;
            String name = new String(pakBytes, i, len, StandardCharsets.US_ASCII).trim();
            if (name.equalsIgnoreCase("GENRL")) {
                genrlPakIndex = i / entrySize;
                break;
            }
        }
        if (genrlPakIndex < 0) {
            throw new IOException("Entri GENRL tidak ditemukan di PakFiles.dat");
        }

        byte[] lkupBytes = readAll(bankLkupDat);
        try (RandomAccessFile raf = new RandomAccessFile(genrl, "r")) {
            int bankCounter = 0;
            for (int off = 0; off + 12 <= lkupBytes.length; off += 12) {
                byte[] rec = new byte[12];
                System.arraycopy(lkupBytes, off, rec, 0, 12);
                rawLookupRecords.add(rec);

                ByteBuffer bb = ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN);
                int pakIdx = bb.get() & 0xFF;
                bb.position(4);
                long bankOffset = bb.getInt() & 0xFFFFFFFFL;
                long bankLength = bb.getInt() & 0xFFFFFFFFL;

                if (pakIdx == genrlPakIndex) {
                    BankEntry bank = new BankEntry();
                    bank.lookupIndex = rawLookupRecords.size() - 1;
                    bank.pakIndex = pakIdx;
                    bank.bankIndexInPak = bankCounter++;

                    raf.seek(bankOffset);
                    byte[] header = new byte[4804];
                    raf.readFully(header);
                    ByteBuffer hbb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                    int numSounds = hbb.getShort() & 0xFFFF;
                    hbb.position(4);

                    int[] sOffsets = new int[numSounds];
                    int[] sLoops = new int[numSounds];
                    int[] sRates = new int[numSounds];
                    int[] sHeads = new int[numSounds];

                    for (int s = 0; s < numSounds; s++) {
                        sOffsets[s] = hbb.getInt();
                        sLoops[s] = hbb.getInt();
                        sRates[s] = hbb.getShort() & 0xFFFF;
                        sHeads[s] = hbb.getShort() & 0xFFFF;
                    }

                    long dataStart = bankOffset + 4804;
                    for (int s = 0; s < numSounds; s++) {
                        long start = dataStart + (sOffsets[s] & 0xFFFFFFFFL);
                        long end = (s + 1 < numSounds)
                                ? dataStart + (sOffsets[s + 1] & 0xFFFFFFFFL)
                                : dataStart + bankLength;
                        int size = (int) Math.max(0, end - start);

                        SoundEntry se = new SoundEntry();
                        se.index = s;
                        se.loopOffset = sLoops[s];
                        se.sampleRate = sRates[s];
                        se.headroom = sHeads[s];
                        se.pcmData = new byte[size];
                        if (size > 0) {
                            raf.seek(start);
                            raf.readFully(se.pcmData);
                        }
                        bank.sounds.add(se);
                    }
                    banks.add(bank);
                }
            }
        }
    }

    public void saveWithBackup() throws IOException {
        if (genrlFile == null || lkupFile == null) throw new IOException("File belum dimuat");

        File genrlBak = new File(genrlFile.getParentFile(), genrlFile.getName() + ".bak");
        File lkupBak = new File(lkupFile.getParentFile(), lkupFile.getName() + ".bak");
        if (!genrlBak.exists()) copyFile(genrlFile, genrlBak);
        if (!lkupBak.exists()) copyFile(lkupFile, lkupBak);

        File tmpGenrl = new File(genrlFile.getParentFile(), "GENRL.tmp");
        try (FileOutputStream fos = new FileOutputStream(tmpGenrl)) {
            long currentOffset = 0;
            for (BankEntry bank : banks) {
                ByteBuffer hbb = ByteBuffer.allocate(4804).order(ByteOrder.LITTLE_ENDIAN);
                hbb.putShort((short) bank.sounds.size());
                hbb.putShort((short) 0);

                int relOffset = 0;
                for (int s = 0; s < bank.sounds.size(); s++) {
                    SoundEntry se = bank.sounds.get(s);
                    hbb.position(4 + s * 12);
                    hbb.putInt(relOffset);
                    hbb.putInt(se.loopOffset);
                    hbb.putShort((short) se.sampleRate);
                    hbb.putShort((short) se.headroom);
                    relOffset += se.pcmData.length;
                }

                fos.write(hbb.array());
                for (SoundEntry se : bank.sounds) {
                    fos.write(se.pcmData);
                    se.modified = false;
                }

                byte[] rec = rawLookupRecords.get(bank.lookupIndex);
                ByteBuffer rbb = ByteBuffer.wrap(rec).order(ByteOrder.LITTLE_ENDIAN);
                rbb.position(4);
                rbb.putInt((int) currentOffset);
                rbb.putInt(relOffset);

                currentOffset += 4804L + relOffset;
            }
        }

        if (genrlFile.exists()) genrlFile.delete();
        if (!tmpGenrl.renameTo(genrlFile)) {
            copyFile(tmpGenrl, genrlFile);
            tmpGenrl.delete();
        }

        try (FileOutputStream lfos = new FileOutputStream(lkupFile)) {
            for (byte[] rec : rawLookupRecords) {
                lfos.write(rec);
            }
        }
    }

    public static DecodedAudio decodeAnyAudioToMonoPcm16(Context ctx, Uri uri) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(ctx, uri, null);
            int trackIndex = -1;
            MediaFormat format = null;
            String mime = null;

            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) {
                    trackIndex = i;
                    format = f;
                    mime = m;
                    break;
                }
            }
            if (trackIndex < 0 || format == null) {
                throw new IOException("Track audio tidak ditemukan di file ini.");
            }

            extractor.selectTrack(trackIndex);
            int sampleRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 22050;
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            ByteArrayOutputStream rawOut = new ByteArrayOutputStream();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;

            while (!outputDone) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            int sampleSize = extractor.readSampleData(inBuf, 0);
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.getSampleTime(), 0);
                                extractor.advance();
                            }
                        }
                    }
                }

                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && info.size > 0) {
                        byte[] chunk = new byte[info.size];
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        outBuf.get(chunk);
                        rawOut.write(chunk);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFmt = codec.getOutputFormat();
                    if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                }
            }

            byte[] pcm = rawOut.toByteArray();
            if (channels > 1) {
                pcm = downmixToMono16(pcm, channels);
            }

            DecodedAudio res = new DecodedAudio();
            res.pcmMono16 = pcm;
            res.sampleRate = sampleRate;
            return res;
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Exception ignored) {}
                try { codec.release(); } catch (Exception ignored) {}
            }
            try { extractor.release(); } catch (Exception ignored) {}
        }
    }

    private static byte[] downmixToMono16(byte[] pcm, int channels) {
        int frameBytes = channels * 2;
        int frames = pcm.length / frameBytes;
        byte[] mono = new byte[frames * 2];
        for (int i = 0; i < frames; i++) {
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                int pos = i * frameBytes + c * 2;
                short sample = (short) ((pcm[pos] & 0xFF) | (pcm[pos + 1] << 8));
                sum += sample;
            }
            short avg = (short) Math.max(-32768, Math.min(32767, sum / channels));
            mono[i * 2] = (byte) (avg & 0xFF);
            mono[i * 2 + 1] = (byte) ((avg >> 8) & 0xFF);
        }
        return mono;
    }

    public static void playSound(SoundEntry se) {
        if (se.pcmData == null || se.pcmData.length == 0 || se.sampleRate <= 0) return;
        new Thread(() -> {
            int bufSize = Math.max(
                    AudioTrack.getMinBufferSize(se.sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT),
                    se.pcmData.length
            );
            AudioTrack track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(se.sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(bufSize)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();
            track.write(se.pcmData, 0, se.pcmData.length);
            track.play();
            try {
                Thread.sleep((long) (se.getDurationSec() * 1000) + 150);
            } catch (InterruptedException ignored) {}
            track.release();
        }).start();
    }

    public static void writeWavFile(byte[] pcmMono16, int sampleRate, File outFile) throws IOException {
        int dataSize = pcmMono16.length;
        int byteRate = sampleRate * 2;

        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        header.putInt(36 + dataSize);
        header.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        header.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        header.putInt(16);
        header.putShort((short) 1);
        header.putShort((short) 1);
        header.putInt(sampleRate);
        header.putInt(byteRate);
        header.putShort((short) 2);
        header.putShort((short) 16);
        header.put("data".getBytes(StandardCharsets.US_ASCII));
        header.putInt(dataSize);

        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            fos.write(header.array());
            fos.write(pcmMono16);
        }
    }

    public static void exportWav(SoundEntry se, File outFile) throws IOException {
        writeWavFile(se.pcmData, se.sampleRate, outFile);
    }

    public static void applyDecodedAudio(SoundEntry se, DecodedAudio audio) {
        se.pcmData = audio.pcmMono16;
        se.sampleRate = audio.sampleRate;
        se.loopOffset = -1;
        se.modified = true;
    }

    private static byte[] readAll(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }
}
