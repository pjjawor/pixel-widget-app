/*
 * Środowisko procesu pomocniczego uruchamianego jako „shell” (app_process).
 *
 * Fragmenty (Workarounds, FakeContext, tworzenie AudioRecord i AudioPolicy) na podstawie scrcpy:
 *   Copyright (C) 2018 Genymobile, Copyright (C) 2018-2025 Romain Vimont
 *   Licensed under the Apache License, Version 2.0 — https://github.com/Genymobile/scrcpy
 * Zmodyfikowane na potrzeby nagrywania rozmów w Pixel Widget.
 */
package com.pixelwidget.shell;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Application;
import android.app.Instrumentation;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Looper;
import android.os.Parcel;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

@SuppressLint({"PrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi", "DiscouragedPrivateApi", "WrongConstant", "MissingPermission"})
public final class ShellEnv {
    public static final String PACKAGE_NAME = "com.android.shell";
    public static final int SHELL_UID = 2000;

    private static Class<?> activityThreadClass;
    private static Object activityThread;
    private static FakeContext fakeContext;

    private ShellEnv() {
    }

    /** Przygotowuje ActivityThread / kontekst tak, jak robi to scrcpy (bez tego AudioRecord nie powstanie). */
    public static synchronized void init() throws Exception {
        if (activityThread != null) return;
        activityThreadClass = Class.forName("android.app.ActivityThread");
        Constructor<?> c = activityThreadClass.getDeclaredConstructor();
        c.setAccessible(true);
        activityThread = c.newInstance();
        Field cur = activityThreadClass.getDeclaredField("sCurrentActivityThread");
        cur.setAccessible(true);
        cur.set(null, activityThread);
        Field sys = activityThreadClass.getDeclaredField("mSystemThread");
        sys.setAccessible(true);
        sys.setBoolean(activityThread, true);

        if (Build.VERSION.SDK_INT >= 31) {
            try {
                Class<?> ccClass = Class.forName("android.app.ConfigurationController");
                Class<?> atiClass = Class.forName("android.app.ActivityThreadInternal");
                Constructor<?> ccCons = ccClass.getDeclaredConstructor(atiClass);
                ccCons.setAccessible(true);
                Object cc = ccCons.newInstance(activityThread);
                Field f = activityThreadClass.getDeclaredField("mConfigurationController");
                f.setAccessible(true);
                f.set(activityThread, cc);
            } catch (Throwable ignored) {
            }
        }
        try {
            Class<?> abd = Class.forName("android.app.ActivityThread$AppBindData");
            Constructor<?> abdc = abd.getDeclaredConstructor();
            abdc.setAccessible(true);
            Object data = abdc.newInstance();
            ApplicationInfo ai = new ApplicationInfo();
            ai.packageName = PACKAGE_NAME;
            Field aif = abd.getDeclaredField("appInfo");
            aif.setAccessible(true);
            aif.set(data, ai);
            Field mb = activityThreadClass.getDeclaredField("mBoundApplication");
            mb.setAccessible(true);
            mb.set(activityThread, data);
        } catch (Throwable ignored) {
        }
        fakeContext = new FakeContext(systemContext());
        try {
            Application app = Instrumentation.newApplication(Application.class, fakeContext);
            Field f = activityThreadClass.getDeclaredField("mInitialApplication");
            f.setAccessible(true);
            f.set(activityThread, app);
        } catch (Throwable ignored) {
        }
    }

    private static Context systemContext() throws Exception {
        Method m = activityThreadClass.getDeclaredMethod("getSystemContext");
        return (Context) m.invoke(activityThread);
    }

    public static Context context() {
        return fakeContext;
    }

    /** Kontekst udający aplikację „com.android.shell” (uid 2000). */
    public static final class FakeContext extends ContextWrapper {
        FakeContext(Context base) {
            super(base);
        }

        @Override
        public String getPackageName() {
            return PACKAGE_NAME;
        }

        @Override
        public String getOpPackageName() {
            return PACKAGE_NAME;
        }

        @TargetApi(31)
        @Override
        public AttributionSource getAttributionSource() {
            return new AttributionSource.Builder(SHELL_UID).setPackageName(PACKAGE_NAME).build();
        }

        @SuppressWarnings("unused")
        public int getDeviceId() {
            return 0;
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public Context createPackageContext(String packageName, int flags) {
            return this;
        }
    }

    // ---------- tworzenie AudioRecord ----------

    public static AudioFormat format(int rate, int channelMask) {
        return new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(channelMask).build();
    }

    /** AudioRecord z podanego źródła (VOICE_CALL, VOICE_UPLINK, MIC…), mono. */
    public static AudioRecord direct(int source, int rate) throws Exception {
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        try {
            AudioRecord.Builder b = new AudioRecord.Builder();
            if (Build.VERSION.SDK_INT >= 31) b.setContext(fakeContext);
            b.setAudioSource(source);
            b.setAudioFormat(format(rate, AudioFormat.CHANNEL_IN_MONO));
            if (min > 0) b.setBufferSizeInBytes(8 * min);
            AudioRecord r = b.build();
            if (r.getState() == AudioRecord.STATE_INITIALIZED) return r;
            r.release();
        } catch (NullPointerException | UnsupportedOperationException ignored) {
            // niektóre nakładki zmieniają konstruktor — niżej ręczna inicjalizacja jak w scrcpy
        }
        return manual(source, rate, AudioFormat.CHANNEL_IN_MONO, 1, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
    }

    /**
     * Przechwytywanie odtwarzanego dźwięku (Android 13+) razem z rozmowami w komunikatorach
     * (voiceCommunicationCaptureAllowed) — dźwięk dalej słychać w telefonie (LOOP_BACK_RENDER).
     */
    @TargetApi(33)
    public static AudioRecord playback(int rate) throws Exception {
        Class<?> ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Object rb = ruleBuilderClass.getConstructor().newInstance();
        ruleBuilderClass.getMethod("setTargetMixRole", int.class).invoke(rb, ruleClass.getField("MIX_ROLE_PLAYERS").getInt(null));
        int[] usages = {
                AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN,
                AudioAttributes.USAGE_VOICE_COMMUNICATION, AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING,
                AudioAttributes.USAGE_ASSISTANT, AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
        };
        int match = ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null);
        Method add = ruleBuilderClass.getMethod("addMixRule", int.class, Object.class);
        for (int u : usages) add.invoke(rb, match, new AudioAttributes.Builder().setUsage(u).build());
        ruleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", boolean.class).invoke(rb, true);
        Object rule = ruleBuilderClass.getMethod("build").invoke(rb);

        Class<?> mixClass = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Object mb = mixBuilderClass.getConstructor(ruleClass).newInstance(rule);
        mixBuilderClass.getMethod("setFormat", AudioFormat.class).invoke(mb, format(rate, AudioFormat.CHANNEL_IN_STEREO));
        mixBuilderClass.getMethod("setRouteFlags", int.class).invoke(mb, mixClass.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null));
        Object mix = mixBuilderClass.getMethod("build").invoke(mb);

        Class<?> policyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
        Class<?> policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object pb = policyBuilderClass.getConstructor(Context.class).newInstance(fakeContext);
        policyBuilderClass.getMethod("addMix", mixClass).invoke(pb, mix);
        Object policy = policyBuilderClass.getMethod("build").invoke(pb);
        Method reg = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", policyClass);
        reg.setAccessible(true);
        int res = (int) reg.invoke(null, policy);
        if (res != 0) throw new RuntimeException("registerAudioPolicy=" + res);
        lastPolicy = policy;
        return (AudioRecord) policyClass.getMethod("createAudioRecordSink", mixClass).invoke(policy, mix);
    }

    private static Object lastPolicy;

    /** Zwalnia politykę przechwytywania odtwarzania (inaczej zostaje zarejestrowana do końca procesu). */
    public static void releasePlayback() {
        Object p = lastPolicy;
        lastPolicy = null;
        if (p == null) return;
        try {
            Class<?> policyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
            Method un = AudioManager.class.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", policyClass);
            un.setAccessible(true);
            un.invoke(null, p);
        } catch (Throwable ignored) {
        }
    }

    /** Ręczne utworzenie AudioRecord (scrcpy: Workarounds.createAudioRecord) dla nakładek, które psują Builder. */
    private static AudioRecord manual(int source, int sampleRate, int channelConfig, int channels, int channelMask, int encoding) throws Exception {
        Constructor<AudioRecord> cons = AudioRecord.class.getDeclaredConstructor(long.class);
        cons.setAccessible(true);
        AudioRecord ar = cons.newInstance(0L);
        set(ar, "mRecordingState", AudioRecord.RECORDSTATE_STOPPED);
        Looper looper = Looper.myLooper();
        if (looper == null) looper = Looper.getMainLooper();
        set(ar, "mInitializationLooper", looper);
        AudioAttributes.Builder ab = new AudioAttributes.Builder();
        AudioAttributes.Builder.class.getMethod("setInternalCapturePreset", int.class).invoke(ab, source);
        AudioAttributes attributes = ab.build();
        set(ar, "mAudioAttributes", attributes);
        Method check = AudioRecord.class.getDeclaredMethod("audioParamCheck", int.class, int.class, int.class);
        check.setAccessible(true);
        check.invoke(ar, source, sampleRate, encoding);
        set(ar, "mChannelCount", channels);
        set(ar, "mChannelMask", channelMask);
        int buf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding) * 8;
        Method bufCheck = AudioRecord.class.getDeclaredMethod("audioBuffSizeCheck", int.class);
        bufCheck.setAccessible(true);
        bufCheck.invoke(ar, buf);
        int[] rates = new int[]{sampleRate};
        int[] session = new int[]{AudioManager.AUDIO_SESSION_ID_GENERATE};
        int result;
        if (Build.VERSION.SDK_INT < 31) {
            Method setup = AudioRecord.class.getDeclaredMethod("native_setup", Object.class, Object.class, int[].class, int.class,
                    int.class, int.class, int.class, int[].class, String.class, long.class);
            setup.setAccessible(true);
            result = (int) setup.invoke(ar, new WeakReference<>(ar), attributes, rates, channelMask, 0, ar.getAudioFormat(), buf, session,
                    PACKAGE_NAME, 0L);
        } else {
            AttributionSource as = fakeContext.getAttributionSource();
            Method scoped = AttributionSource.class.getDeclaredMethod("asScopedParcelState");
            scoped.setAccessible(true);
            try (AutoCloseable state = (AutoCloseable) scoped.invoke(as)) {
                Parcel parcel = (Parcel) state.getClass().getDeclaredMethod("getParcel").invoke(state);
                if (Build.VERSION.SDK_INT < 34) {
                    Method setup = AudioRecord.class.getDeclaredMethod("native_setup", Object.class, Object.class, int[].class,
                            int.class, int.class, int.class, int.class, int[].class, Parcel.class, long.class, int.class);
                    setup.setAccessible(true);
                    result = (int) setup.invoke(ar, new WeakReference<>(ar), attributes, rates, channelMask, 0, ar.getAudioFormat(), buf, session,
                            parcel, 0L, 0);
                } else {
                    Method setup = AudioRecord.class.getDeclaredMethod("native_setup", Object.class, Object.class, int[].class,
                            int.class, int.class, int.class, int.class, int[].class, Parcel.class, long.class, int.class, int.class);
                    setup.setAccessible(true);
                    result = (int) setup.invoke(ar, new WeakReference<>(ar), attributes, rates, channelMask, 0, ar.getAudioFormat(), buf, session,
                            parcel, 0L, 0, 0);
                }
            }
        }
        if (result != AudioRecord.SUCCESS) throw new RuntimeException("AudioRecord init " + result);
        set(ar, "mSampleRate", rates[0]);
        set(ar, "mSessionId", session[0]);
        set(ar, "mState", AudioRecord.STATE_INITIALIZED);
        return ar;
    }

    private static void set(Object o, String name, Object v) throws Exception {
        Field f = AudioRecord.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(o, v);
    }

    /** Źródła po nazwie (protokół demona). */
    public static int sourceOf(String name) {
        switch (name) {
            case "call": return MediaRecorder.AudioSource.VOICE_CALL;
            case "up": return MediaRecorder.AudioSource.VOICE_UPLINK;
            case "down": return MediaRecorder.AudioSource.VOICE_DOWNLINK;
            case "vc": return MediaRecorder.AudioSource.VOICE_COMMUNICATION;
            case "vr": return MediaRecorder.AudioSource.VOICE_RECOGNITION;
            case "mic": return MediaRecorder.AudioSource.MIC;
            default: return -1;
        }
    }
}
