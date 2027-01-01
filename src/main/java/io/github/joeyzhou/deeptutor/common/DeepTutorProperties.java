package io.github.joeyzhou.deeptutor.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

@ConfigurationProperties(prefix = "deeptutor")
public class DeepTutorProperties {

    private Storage storage = new Storage();
    private Upstream upstream = new Upstream();
    private Safety safety = new Safety();
    private Voice voice = new Voice();
    private Billing billing = new Billing();
    private Wechat wechat = new Wechat();
    private Context context = new Context();
    private Demo demo = new Demo();

    public Storage getStorage() {
        return storage;
    }

    public void setStorage(Storage storage) {
        this.storage = storage;
    }

    public Upstream getUpstream() {
        return upstream;
    }

    public void setUpstream(Upstream upstream) {
        this.upstream = upstream;
    }

    public Safety getSafety() {
        return safety;
    }

    public void setSafety(Safety safety) {
        this.safety = safety;
    }

    public Voice getVoice() {
        return voice;
    }

    public void setVoice(Voice voice) {
        this.voice = voice;
    }

    public Billing getBilling() {
        return billing;
    }

    public void setBilling(Billing billing) {
        this.billing = billing;
    }

    public Wechat getWechat() {
        return wechat;
    }

    public void setWechat(Wechat wechat) {
        this.wechat = wechat;
    }

    public Context getContext() {
        return context;
    }

    public void setContext(Context context) {
        this.context = context;
    }

    public Demo getDemo() {
        return demo;
    }

    public void setDemo(Demo demo) {
        this.demo = demo;
    }

    public static class Storage {
        private String coursewareDir = "./data/courseware";

        public String getCoursewareDir() {
            return coursewareDir;
        }

        public void setCoursewareDir(String coursewareDir) {
            this.coursewareDir = coursewareDir;
        }
    }

    public static class Upstream {
        private boolean enabled = false;
        private String url = "http://deeptutor-engine:8001";
        private String apiKey = "";
        private String protocol = "auto";
        private int timeoutSeconds = 15;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getProtocol() {
            return protocol;
        }

        public void setProtocol(String protocol) {
            this.protocol = protocol;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }
    }

    public static class Safety {
        private int defaultDailyMinutes = 90;
        private int defaultDailyTurns = 60;
        private String defaultCurfewStart = "22:00";
        private String defaultCurfewEnd = "07:00";
        private String defaultTimezone = "Asia/Shanghai";
        private int minutesPerTurn = 3;
        private boolean useRedisCounter = true;
        private String onnxModelPath = "./models/minor-safety-classifier.onnx";

        public int getDefaultDailyMinutes() {
            return defaultDailyMinutes;
        }

        public void setDefaultDailyMinutes(int defaultDailyMinutes) {
            this.defaultDailyMinutes = defaultDailyMinutes;
        }

        public int getDefaultDailyTurns() {
            return defaultDailyTurns;
        }

        public void setDefaultDailyTurns(int defaultDailyTurns) {
            this.defaultDailyTurns = defaultDailyTurns;
        }

        public String getDefaultCurfewStart() {
            return defaultCurfewStart;
        }

        public void setDefaultCurfewStart(String defaultCurfewStart) {
            this.defaultCurfewStart = defaultCurfewStart;
        }

        public String getDefaultCurfewEnd() {
            return defaultCurfewEnd;
        }

        public void setDefaultCurfewEnd(String defaultCurfewEnd) {
            this.defaultCurfewEnd = defaultCurfewEnd;
        }

        public String getDefaultTimezone() {
            return defaultTimezone;
        }

        public void setDefaultTimezone(String defaultTimezone) {
            this.defaultTimezone = defaultTimezone;
        }

        public int getMinutesPerTurn() {
            return minutesPerTurn;
        }

        public void setMinutesPerTurn(int minutesPerTurn) {
            this.minutesPerTurn = minutesPerTurn;
        }

        public boolean isUseRedisCounter() {
            return useRedisCounter;
        }

        public void setUseRedisCounter(boolean useRedisCounter) {
            this.useRedisCounter = useRedisCounter;
        }

        public String getOnnxModelPath() {
            return onnxModelPath;
        }

        public void setOnnxModelPath(String onnxModelPath) {
            this.onnxModelPath = onnxModelPath;
        }
    }

    public static class Voice {
        private boolean enabled = true;
        private String turnModelPath = "./models/voice-edge-clean.onnx";
        private long silenceCommitMs = 650;
        private long bargeInMinSpeechMs = 240;
        private double vadRmsThreshold = 0.018;
        private double charsPerSecond = 5.2;
        private boolean asrEnabled = true;
        private String asrBaseUrl = "";
        private String asrApiKey = "";
        private String asrModel = "whisper-1";
        private String asrLanguage = "zh";
        private boolean ttsEnabled = true;
        private String ttsBaseUrl = "";
        private String ttsApiKey = "";
        private String ttsModel = "tts-1";
        private String ttsVoice = "alloy";
        private String ttsFormat = "mp3";
        private int speechTimeoutSeconds = 20;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getTurnModelPath() {
            return turnModelPath;
        }

        public void setTurnModelPath(String turnModelPath) {
            this.turnModelPath = turnModelPath;
        }

        public long getSilenceCommitMs() {
            return silenceCommitMs;
        }

        public void setSilenceCommitMs(long silenceCommitMs) {
            this.silenceCommitMs = silenceCommitMs;
        }

        public long getBargeInMinSpeechMs() {
            return bargeInMinSpeechMs;
        }

        public void setBargeInMinSpeechMs(long bargeInMinSpeechMs) {
            this.bargeInMinSpeechMs = bargeInMinSpeechMs;
        }

        public double getVadRmsThreshold() {
            return vadRmsThreshold;
        }

        public void setVadRmsThreshold(double vadRmsThreshold) {
            this.vadRmsThreshold = vadRmsThreshold;
        }

        public double getCharsPerSecond() {
            return charsPerSecond;
        }

        public void setCharsPerSecond(double charsPerSecond) {
            this.charsPerSecond = charsPerSecond;
        }

        public boolean isAsrEnabled() {
            return asrEnabled;
        }

        public void setAsrEnabled(boolean asrEnabled) {
            this.asrEnabled = asrEnabled;
        }

        public String getAsrBaseUrl() {
            return asrBaseUrl;
        }

        public void setAsrBaseUrl(String asrBaseUrl) {
            this.asrBaseUrl = asrBaseUrl;
        }

        public String getAsrApiKey() {
            return asrApiKey;
        }

        public void setAsrApiKey(String asrApiKey) {
            this.asrApiKey = asrApiKey;
        }

        public String getAsrModel() {
            return asrModel;
        }

        public void setAsrModel(String asrModel) {
            this.asrModel = asrModel;
        }

        public String getAsrLanguage() {
            return asrLanguage;
        }

        public void setAsrLanguage(String asrLanguage) {
            this.asrLanguage = asrLanguage;
        }

        public boolean isTtsEnabled() {
            return ttsEnabled;
        }

        public void setTtsEnabled(boolean ttsEnabled) {
            this.ttsEnabled = ttsEnabled;
        }

        public String getTtsBaseUrl() {
            return ttsBaseUrl;
        }

        public void setTtsBaseUrl(String ttsBaseUrl) {
            this.ttsBaseUrl = ttsBaseUrl;
        }

        public String getTtsApiKey() {
            return ttsApiKey;
        }

        public void setTtsApiKey(String ttsApiKey) {
            this.ttsApiKey = ttsApiKey;
        }

        public String getTtsModel() {
            return ttsModel;
        }

        public void setTtsModel(String ttsModel) {
            this.ttsModel = ttsModel;
        }

        public String getTtsVoice() {
            return ttsVoice;
        }

        public void setTtsVoice(String ttsVoice) {
            this.ttsVoice = ttsVoice;
        }

        public String getTtsFormat() {
            return ttsFormat;
        }

        public void setTtsFormat(String ttsFormat) {
            this.ttsFormat = ttsFormat;
        }

        public int getSpeechTimeoutSeconds() {
            return speechTimeoutSeconds;
        }

        public void setSpeechTimeoutSeconds(int speechTimeoutSeconds) {
            this.speechTimeoutSeconds = speechTimeoutSeconds;
        }
    }

    public static class Billing {
        private BigDecimal centsPer1kTokens = new BigDecimal("0.20");
        private BigDecimal centsPerVoiceMinute = new BigDecimal("3.00");
        private String errorModelPath = "./models/socratic-error-classifier.onnx";

        public BigDecimal getCentsPer1kTokens() {
            return centsPer1kTokens;
        }

        public void setCentsPer1kTokens(BigDecimal centsPer1kTokens) {
            this.centsPer1kTokens = centsPer1kTokens;
        }

        public BigDecimal getCentsPerVoiceMinute() {
            return centsPerVoiceMinute;
        }

        public void setCentsPerVoiceMinute(BigDecimal centsPerVoiceMinute) {
            this.centsPerVoiceMinute = centsPerVoiceMinute;
        }

        public String getErrorModelPath() {
            return errorModelPath;
        }

        public void setErrorModelPath(String errorModelPath) {
            this.errorModelPath = errorModelPath;
        }
    }

    public static class Wechat {
        private String appId = "";
        private String appSecret = "";
        private String mchId = "";
        private String notifySecret = "change-me-wechat-notify-secret";

        public String getAppId() {
            return appId;
        }

        public void setAppId(String appId) {
            this.appId = appId;
        }

        public String getAppSecret() {
            return appSecret;
        }

        public void setAppSecret(String appSecret) {
            this.appSecret = appSecret;
        }

        public String getMchId() {
            return mchId;
        }

        public void setMchId(String mchId) {
            this.mchId = mchId;
        }

        public String getNotifySecret() {
            return notifySecret;
        }

        public void setNotifySecret(String notifySecret) {
            this.notifySecret = notifySecret;
        }
    }

    public static class Context {
        private int maxContextTokens = 4096;
        private int systemPromptReserveTokens = 320;
        private int keepRecentTurns = 4;
        private double compactSuggestRatio = 0.75;

        public int getMaxContextTokens() {
            return maxContextTokens;
        }

        public void setMaxContextTokens(int maxContextTokens) {
            this.maxContextTokens = maxContextTokens;
        }

        public int getSystemPromptReserveTokens() {
            return systemPromptReserveTokens;
        }

        public void setSystemPromptReserveTokens(int systemPromptReserveTokens) {
            this.systemPromptReserveTokens = systemPromptReserveTokens;
        }

        public int getKeepRecentTurns() {
            return keepRecentTurns;
        }

        public void setKeepRecentTurns(int keepRecentTurns) {
            this.keepRecentTurns = keepRecentTurns;
        }

        public double getCompactSuggestRatio() {
            return compactSuggestRatio;
        }

        public void setCompactSuggestRatio(double compactSuggestRatio) {
            this.compactSuggestRatio = compactSuggestRatio;
        }
    }

    public static class Demo {
        private boolean seedEnabled = true;
        private boolean seedSampleCourseware = false;

        public boolean isSeedEnabled() {
            return seedEnabled;
        }

        public void setSeedEnabled(boolean seedEnabled) {
            this.seedEnabled = seedEnabled;
        }

        public boolean isSeedSampleCourseware() {
            return seedSampleCourseware;
        }

        public void setSeedSampleCourseware(boolean seedSampleCourseware) {
            this.seedSampleCourseware = seedSampleCourseware;
        }
    }
}
