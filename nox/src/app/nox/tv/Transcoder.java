package app.nox.tv;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.view.Surface;

import org.json.JSONObject;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Re-encodes a downloaded video to HEVC (H.265) with the phone's own hardware encoder.
 * The original is deleted only after the new file has been written and checked.
 */
public class Transcoder {
    static volatile boolean running, cancel;
    public static boolean busy() { return running; }
    public static void stop() { cancel = true; }

    static final int SURFACE = 0x7F000789; // COLOR_FormatSurface

    static String findCodec(String mime, boolean encoder) {
        MediaCodecInfo[] all = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
        for (MediaCodecInfo i : all) {
            if (i.isEncoder() != encoder) continue;
            for (String t : i.getSupportedTypes()) if (t.equalsIgnoreCase(mime)) return i.getName();
        }
        return null;
    }

    public static String caps() {
        try {
            JSONObject o = new JSONObject();
            o.put("hevcDecode", findCodec("video/hevc", false) != null);
            o.put("hevcEncode", findCodec("video/hevc", true) != null);
            o.put("avcEncode", findCodec("video/avc", true) != null);
            return o.toString();
        } catch (Exception e) { return "{}"; }
    }

    static class Sample { int track; byte[] data; MediaCodec.BufferInfo info; }

    public static void start(final Context ctx, final String id, final String srcName, final String quality, final Downloads.Emit out) {
        if (running) { send(out, id, "failed", 0, null, 0, "Another video is being compressed"); return; }
        running = true;
        cancel = false;
        Downloads.hold(ctx, true);
        new Thread(new Runnable() {
            @Override public void run() {
                File src = new File(Store.dlDir(ctx), Store.safe(srcName));
                File tmp = new File(Store.tmpDir(ctx), Store.safe(id) + ".mp4");
                try {
                    String res = transcode(src, tmp, quality, id, out);
                    if (cancel) { tmp.delete(); send(out, id, "cancelled", 0, null, src.length(), null); return; }
                    if (!verify(src, tmp)) { tmp.delete(); throw new Exception("The compressed copy didn't check out, so your original is kept"); }
                    String base = srcName.contains(".") ? srcName.substring(0, srcName.lastIndexOf('.')) : srcName;
                    File fin = new File(Store.dlDir(ctx), Store.safe(base) + ".mp4");
                    long before = src.length();
                    if (fin.getAbsolutePath().equals(src.getAbsolutePath())) {
                        File bak = new File(Store.tmpDir(ctx), Store.safe(id) + ".orig");
                        if (!src.renameTo(bak)) throw new Exception("Could not replace the original");
                        if (!copyMove(tmp, fin)) { bak.renameTo(src); throw new Exception("Could not replace the original"); }
                        bak.delete();
                    } else {
                        if (!copyMove(tmp, fin)) throw new Exception("Could not save the compressed copy");
                        src.delete();
                    }
                    JSONObject o = new JSONObject();
                    o.put("id", id).put("state", "done").put("file", fin.getName()).put("before", before).put("after", fin.length()).put("codec", res);
                    out.emit(o.toString());
                } catch (Throwable e) {
                    tmp.delete();
                    send(out, id, "failed", 0, null, 0, String.valueOf(e.getMessage()));
                } finally {
                    running = false;
                    Downloads.hold(ctx, false);
                }
            }
        }, "compress").start();
    }

    static boolean copyMove(File a, File b) {
        if (b.exists()) b.delete();
        if (a.renameTo(b)) return true;
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(a);
            java.io.FileOutputStream o = new java.io.FileOutputStream(b);
            byte[] buf = new byte[1 << 16]; int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            in.close(); o.close();
            a.delete();
            return true;
        } catch (Exception e) { return false; }
    }

    static long durationUs(File f) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getPath());
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? -1 : Long.parseLong(d) * 1000;
        } catch (Exception e) { return -1; } finally { try { r.release(); } catch (Exception ignored) { } }
    }

    static boolean verify(File src, File out) {
        if (!out.isFile() || out.length() < 1024) return false;
        MediaExtractor x = new MediaExtractor();
        try {
            x.setDataSource(out.getPath());
            boolean video = false;
            for (int i = 0; i < x.getTrackCount(); i++) if (x.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith("video/")) video = true;
            if (!video) return false;
        } catch (Exception e) { return false; } finally { x.release(); }
        long a = durationUs(src), b = durationUs(out);
        if (a <= 0 || b <= 0) return b > 0;
        return Math.abs(a - b) <= Math.max(3_000_000L, a / 33);
    }

    static String transcode(File src, File tmp, String quality, String id, Downloads.Emit out) throws Exception {
        MediaExtractor vx = new MediaExtractor();
        vx.setDataSource(src.getPath());
        int vt = -1, at = -1;
        MediaFormat vf = null, af = null;
        for (int i = 0; i < vx.getTrackCount(); i++) {
            MediaFormat f = vx.getTrackFormat(i);
            String m = f.getString(MediaFormat.KEY_MIME);
            if (vt < 0 && m.startsWith("video/")) { vt = i; vf = f; }
            else if (at < 0 && m.startsWith("audio/")) { at = i; af = f; }
        }
        if (vt < 0) throw new Exception("No video track found");
        vx.selectTrack(vt);
        int w = vf.getInteger(MediaFormat.KEY_WIDTH), h = vf.getInteger(MediaFormat.KEY_HEIGHT);
        long dur = vf.containsKey(MediaFormat.KEY_DURATION) ? vf.getLong(MediaFormat.KEY_DURATION) : durationUs(src);
        int fps = vf.containsKey(MediaFormat.KEY_FRAME_RATE) ? safeInt(vf, MediaFormat.KEY_FRAME_RATE, 30) : 30;
        if (fps <= 0 || fps > 120) fps = 30;
        int rot = vf.containsKey("rotation-degrees") ? vf.getInteger("rotation-degrees") : 0;

        String encMime = findCodec("video/hevc", true) != null ? "video/hevc" : "video/avc";
        double bpp = "small".equals(quality) ? 0.045 : "high".equals(quality) ? 0.11 : 0.07;
        if (encMime.equals("video/avc")) bpp *= 1.5;
        long bitrate = (long) (w * (long) h * fps * bpp);
        if (dur > 0) {
            long srcRate = src.length() * 8L * 1_000_000L / dur;
            bitrate = Math.min(bitrate, (long) (srcRate * 0.6));
        }
        bitrate = Math.max(bitrate, 350_000);

        MediaFormat ef = MediaFormat.createVideoFormat(encMime, w, h);
        ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, SURFACE);
        ef.setInteger(MediaFormat.KEY_BIT_RATE, (int) Math.min(bitrate, Integer.MAX_VALUE));
        ef.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        MediaCodec enc = MediaCodec.createEncoderByType(encMime);
        try { enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); }
        catch (Exception e) {
            enc.release();
            if (!encMime.equals("video/avc")) {
                encMime = "video/avc";
                ef.setString(MediaFormat.KEY_MIME, encMime);
                enc = MediaCodec.createEncoderByType(encMime);
                enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            } else throw e;
        }
        Surface surf = enc.createInputSurface();
        enc.start();
        MediaCodec dec = MediaCodec.createDecoderByType(vf.getString(MediaFormat.KEY_MIME));
        dec.configure(vf, surf, null, 0);
        dec.start();

        // audio: copy AAC as it is, otherwise decode and encode to AAC
        MediaExtractor ax = null;
        boolean aCopy = false;
        MediaCodec adec = null, aenc = null;
        if (at >= 0) {
            ax = new MediaExtractor();
            ax.setDataSource(src.getPath());
            ax.selectTrack(at);
            String am = af.getString(MediaFormat.KEY_MIME);
            if ("audio/mp4a-latm".equals(am)) aCopy = true;
            else {
                try {
                    af.setInteger("max-output-channel_count", 2);
                    adec = MediaCodec.createDecoderByType(am);
                    adec.configure(af, null, null, 0);
                    adec.start();
                } catch (Exception e) { throw new Exception("This video's sound format (" + am + ") can't be converted on this phone"); }
            }
        }

        MediaMuxer mux = new MediaMuxer(tmp.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        if (rot != 0) mux.setOrientationHint(rot);
        int muxV = -1, muxA = -1;
        if (aCopy) muxA = mux.addTrack(af);
        boolean started = false;
        boolean needA = at >= 0;
        List<Sample> pending = new ArrayList<>();

        MediaCodec.BufferInfo di = new MediaCodec.BufferInfo(), ei = new MediaCodec.BufferInfo();
        MediaCodec.BufferInfo adi = new MediaCodec.BufferInfo(), aei = new MediaCodec.BufferInfo();
        boolean vIn = false, vDec = false, vEnc = false;
        boolean aIn = false, aDecDone = !needA || aCopy, aEnc = !needA || aCopy, aCopyDone = !aCopy;
        ArrayDeque<byte[]> pcm = new ArrayDeque<>();
        int pcmBytes = 0, pcmOff = 0;
        int aRate = 44100, aCh = 2, aSrcCh = 2;
        long aStartPts = -1, aBytesIn = 0;
        boolean aEncEosSent = false;
        long lastVidPts = 0, lastEmit = 0;
        ByteBuffer copyBuf = aCopy ? ByteBuffer.allocateDirect(1 << 20) : null;

        try {
            while (!(vEnc && aEnc && aCopyDone)) {
                if (cancel) break;
                // video decoder input
                if (!vIn) {
                    int i = dec.dequeueInputBuffer(2000);
                    if (i >= 0) {
                        ByteBuffer b = dec.getInputBuffer(i);
                        int sz = vx.readSampleData(b, 0);
                        if (sz < 0) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); vIn = true; }
                        else { dec.queueInputBuffer(i, 0, sz, vx.getSampleTime(), 0); vx.advance(); }
                    }
                }
                // video decoder output, drawn straight onto the encoder's surface
                if (!vDec) {
                    int o = dec.dequeueOutputBuffer(di, 2000);
                    if (o >= 0) {
                        boolean eos = (di.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        dec.releaseOutputBuffer(o, di.size > 0);
                        if (di.size > 0) lastVidPts = di.presentationTimeUs;
                        if (eos) { enc.signalEndOfInputStream(); vDec = true; }
                    }
                }
                // video encoder output
                if (!vEnc) {
                    int o = enc.dequeueOutputBuffer(ei, 2000);
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        muxV = mux.addTrack(enc.getOutputFormat());
                    } else if (o >= 0) {
                        ByteBuffer ob = enc.getOutputBuffer(o);
                        if ((ei.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) ei.size = 0;
                        if (ei.size > 0 && muxV >= 0) {
                            if (started) mux.writeSampleData(muxV, ob, ei);
                            else pending.add(copy(muxV, ob, ei));
                        }
                        enc.releaseOutputBuffer(o, false);
                        if ((ei.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) vEnc = true;
                    }
                }
                // audio: decode
                if (adec != null && !aDecDone) {
                    if (!aIn && pcmBytes < 4_000_000) {
                        int i = adec.dequeueInputBuffer(1000);
                        if (i >= 0) {
                            ByteBuffer b = adec.getInputBuffer(i);
                            int sz = ax.readSampleData(b, 0);
                            if (sz < 0) { adec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); aIn = true; }
                            else { if (aStartPts < 0) aStartPts = ax.getSampleTime(); adec.queueInputBuffer(i, 0, sz, ax.getSampleTime(), 0); ax.advance(); }
                        }
                    }
                    int o = adec.dequeueOutputBuffer(adi, 1000);
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat pf = adec.getOutputFormat();
                        aRate = pf.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        aSrcCh = pf.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        aCh = Math.min(2, aSrcCh);
                        if (aenc == null) {
                            MediaFormat aef = MediaFormat.createAudioFormat("audio/mp4a-latm", aRate, aCh);
                            aef.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                            aef.setInteger(MediaFormat.KEY_BIT_RATE, 160_000);
                            aef.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 << 16);
                            aenc = MediaCodec.createEncoderByType("audio/mp4a-latm");
                            aenc.configure(aef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                            aenc.start();
                        }
                    } else if (o >= 0) {
                        ByteBuffer b = adec.getOutputBuffer(o);
                        if (adi.size > 0) {
                            b.position(adi.offset); b.limit(adi.offset + adi.size);
                            byte[] raw = new byte[adi.size];
                            b.get(raw);
                            if (aSrcCh > 2) raw = downmix(raw, aSrcCh);
                            pcm.add(raw); pcmBytes += raw.length;
                        }
                        adec.releaseOutputBuffer(o, false);
                        if ((adi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) aDecDone = true;
                    }
                }
                // audio: encode to AAC
                if (aenc != null && !aEnc) {
                    if (!aEncEosSent && (!pcm.isEmpty() || aDecDone)) {
                        int i = aenc.dequeueInputBuffer(1000);
                        if (i >= 0) {
                            ByteBuffer b = aenc.getInputBuffer(i);
                            b.clear();
                            long pts = Math.max(0, aStartPts) + aBytesIn * 1_000_000L / (2L * aCh * aRate);
                            int put = 0;
                            while (!pcm.isEmpty() && b.remaining() > 0) {
                                byte[] head = pcm.peek();
                                int n = Math.min(b.remaining(), head.length - pcmOff);
                                b.put(head, pcmOff, n);
                                pcmOff += n; put += n;
                                if (pcmOff >= head.length) { pcm.poll(); pcmBytes -= head.length; pcmOff = 0; }
                            }
                            if (put > 0) { aenc.queueInputBuffer(i, 0, put, pts, 0); aBytesIn += put; }
                            else if (aDecDone && pcm.isEmpty()) { aenc.queueInputBuffer(i, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); aEncEosSent = true; }
                            else aenc.queueInputBuffer(i, 0, 0, pts, 0);
                        }
                    }
                    int o = aenc.dequeueOutputBuffer(aei, 1000);
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) muxA = mux.addTrack(aenc.getOutputFormat());
                    else if (o >= 0) {
                        ByteBuffer ob = aenc.getOutputBuffer(o);
                        if ((aei.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) aei.size = 0;
                        if (aei.size > 0 && muxA >= 0) {
                            if (started) mux.writeSampleData(muxA, ob, aei);
                            else pending.add(copy(muxA, ob, aei));
                        }
                        aenc.releaseOutputBuffer(o, false);
                        if ((aei.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) aEnc = true;
                    }
                } else if (adec != null && aDecDone && aenc == null) aEnc = true;

                if (!started && muxV >= 0 && (!needA || muxA >= 0)) {
                    mux.start();
                    started = true;
                    for (Sample s : pending) mux.writeSampleData(s.track, ByteBuffer.wrap(s.data), s.info);
                    pending.clear();
                }
                // audio: copy AAC as is, kept roughly level with the video
                if (aCopy && started && !aCopyDone) {
                    for (int k = 0; k < 8; k++) {
                        long t = ax.getSampleTime();
                        if (t < 0) { aCopyDone = true; break; }
                        if (!vEnc && t > lastVidPts + 1_000_000) break;
                        copyBuf.clear();
                        int sz = ax.readSampleData(copyBuf, 0);
                        if (sz < 0) { aCopyDone = true; break; }
                        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
                        bi.set(0, sz, t, (ax.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                        mux.writeSampleData(muxA, copyBuf, bi);
                        ax.advance();
                    }
                }
                long now = System.currentTimeMillis();
                if (now - lastEmit > 600 && dur > 0) {
                    lastEmit = now;
                    JSONObject o = new JSONObject();
                    o.put("id", id).put("state", "running").put("progress", Math.min(0.999, lastVidPts / (double) dur));
                    out.emit(o.toString());
                }
            }
        } finally {
            try { dec.stop(); } catch (Exception ignored) { } dec.release();
            try { enc.stop(); } catch (Exception ignored) { } enc.release();
            surf.release();
            if (adec != null) { try { adec.stop(); } catch (Exception ignored) { } adec.release(); }
            if (aenc != null) { try { aenc.stop(); } catch (Exception ignored) { } aenc.release(); }
            vx.release();
            if (ax != null) ax.release();
            if (started) { try { mux.stop(); } catch (Exception ignored) { } }
            try { mux.release(); } catch (Exception ignored) { }
        }
        if (!cancel && !started) throw new Exception("Nothing was written");
        return encMime.equals("video/hevc") ? "HEVC" : "H.264";
    }

    static int safeInt(MediaFormat f, String k, int def) {
        try { return f.getInteger(k); } catch (Exception e) { try { return (int) f.getFloat(k); } catch (Exception e2) { return def; } }
    }

    static Sample copy(int track, ByteBuffer b, MediaCodec.BufferInfo i) {
        Sample s = new Sample();
        s.track = track;
        s.data = new byte[i.size];
        b.position(i.offset); b.limit(i.offset + i.size);
        b.get(s.data);
        s.info = new MediaCodec.BufferInfo();
        s.info.set(0, i.size, i.presentationTimeUs, i.flags);
        return s;
    }

    /** Keeps front left and right from a many-channel 16-bit stream. */
    static byte[] downmix(byte[] raw, int ch) {
        ByteBuffer in = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int frames = raw.length / (2 * ch);
        ByteBuffer o = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int f = 0; f < frames; f++) {
            int base = f * ch * 2;
            o.putShort(in.getShort(base));
            o.putShort(in.getShort(base + 2));
        }
        return o.array();
    }

    static void send(Downloads.Emit out, String id, String state, double p, String file, long size, String err) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", id).put("state", state).put("progress", p);
            if (file != null) o.put("file", file);
            if (err != null) o.put("error", err);
            out.emit(o.toString());
        } catch (Exception ignored) { }
    }
}
