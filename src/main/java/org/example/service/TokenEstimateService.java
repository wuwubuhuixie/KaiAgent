package org.example.service;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;
import com.knuddels.jtokkit.api.EncodingType;
import org.example.config.KaiAgentProperties;

import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 使用 jtokkit 对文本做本地 token 计数，用于上下文预算（与厂商 tokenizer 近似）。
 */
@Service
public class TokenEstimateService {

    private static final Logger logger = LoggerFactory.getLogger(TokenEstimateService.class);

    private final Encoding encoding;

    public TokenEstimateService(KaiAgentProperties kaiAgentProperties) {
        EncodingRegistry registry = Encodings.newDefaultEncodingRegistry();
        Encoding enc = resolveEncoding(registry, kaiAgentProperties.getContext().getJtokkitEncoding());
        this.encoding = enc;
        logger.info("Token 估算使用 jtokkit encoding 配置: {}", kaiAgentProperties.getContext().getJtokkitEncoding());
    }

    private static Encoding resolveEncoding(EncodingRegistry registry, String name) {
        if (name == null || name.isBlank()) {
            return registry.getEncoding(EncodingType.CL100K_BASE);
        }
        String n = name.trim().toLowerCase(Locale.ROOT);
        for (EncodingType t : EncodingType.values()) {
            if (t.name().toLowerCase(Locale.ROOT).equals(n)
                    || t.name().toLowerCase(Locale.ROOT).replace("_", "").equals(n.replace("_", ""))) {
                return registry.getEncoding(t);
            }
        }
        return registry.getEncoding(EncodingType.CL100K_BASE);
    }

    public int countTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return encoding.countTokens(text);
    }
}
