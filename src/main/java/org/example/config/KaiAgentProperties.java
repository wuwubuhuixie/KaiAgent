package org.example.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 用户画像、上下文治理、模型写画像开关等本地助手配置。
 */
@ConfigurationProperties(prefix = "kaiagent")
public class KaiAgentProperties {

    /**
     * 单机默认用户主键，对应 kai_user_profile.user_id。
     */
    private String defaultUserId = "local";

    private final Context context = new Context();
    private final UserProfile userProfile = new UserProfile();

    public String getDefaultUserId() {
        return defaultUserId;
    }

    public void setDefaultUserId(String defaultUserId) {
        this.defaultUserId = defaultUserId;
    }

    public Context getContext() {
        return context;
    }

    public UserProfile getUserProfile() {
        return userProfile;
    }

    public static class Context {
        /**
         * jtokkit 编码名，用于本地 token 预算估算（与厂商计费 token 近似，非逐字一致）。
         */
        private String jtokkitEncoding = "cl100k_base";
        /**
         * 注入 system 提示的总 token 上限（含基础说明、画像块、历史块与收尾句）。
         */
        private int maxInjectTokens = 8000;
        /**
         * 是否写入 kai_context_metric。
         */
        private boolean metricEnabled = true;

        public String getJtokkitEncoding() {
            return jtokkitEncoding;
        }

        public void setJtokkitEncoding(String jtokkitEncoding) {
            this.jtokkitEncoding = jtokkitEncoding;
        }

        public int getMaxInjectTokens() {
            return maxInjectTokens;
        }

        public void setMaxInjectTokens(int maxInjectTokens) {
            this.maxInjectTokens = maxInjectTokens;
        }

        public boolean isMetricEnabled() {
            return metricEnabled;
        }

        public void setMetricEnabled(boolean metricEnabled) {
            this.metricEnabled = metricEnabled;
        }
    }

    public static class UserProfile {
        /**
         * 是否向 Agent 注册 mergeUserProfile 工具，允许模型合并写入画像。
         */
        private boolean llmWriteEnabled = true;
        /**
         * notes 字段最大字符数（库中为 TEXT，此处做应用层硬限制）。
         */
        private int notesMaxChars = 2000;

        public boolean isLlmWriteEnabled() {
            return llmWriteEnabled;
        }

        public void setLlmWriteEnabled(boolean llmWriteEnabled) {
            this.llmWriteEnabled = llmWriteEnabled;
        }

        public int getNotesMaxChars() {
            return notesMaxChars;
        }

        public void setNotesMaxChars(int notesMaxChars) {
            this.notesMaxChars = notesMaxChars;
        }
    }
}
