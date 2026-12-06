package com.decisiondesk.decision.system1;

import java.net.http.HttpClient;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.decisiondesk.config.DecisionDeskProperties;

/**
 * HTTP adapter for System 1 (Laya, {@code POST /v1/systemone}). One question per request, so a slow or failed
 * decision never holds up the others. Booleans go on the wire as a 2-option choice {YES, NO} (docs/05 §4).
 * The response is read leniently (answers keyed by question, with a probability map or an answer + confidence),
 * because the exact laya-serve response shape is confirmed only in the spike.
 */
@Component
public class SystemOneClient {

    private static final Logger log = LoggerFactory.getLogger(SystemOneClient.class);

    private final RestClient http;
    private final JsonMapper json;
    private final String model;
    private final int maxRetries;

    public SystemOneClient(JsonMapper json, DecisionDeskProperties properties) {
        DecisionDeskProperties.System1 config = properties.system1();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(config.connectTimeout()).build());
        factory.setReadTimeout(config.readTimeout());
        this.http = RestClient.builder().baseUrl(config.baseUrl()).requestFactory(factory).build();
        this.json = json;
        this.model = config.model();
        this.maxRetries = config.maxRetries();
    }

    /**
     * @param state   compact state: policy text plus the applicant facts this decision needs
     * @param options option key → meaning
     * @return option key → probability, normalized to sum 1
     * @throws SystemOneException after the retries fail or the reply cannot be read
     */
    public Map<String, Double> choose(String key, String instructions, Map<String, String> options,
            Map<String, Object> state) {
        Map<String, Object> question = new LinkedHashMap<>();
        question.put("type", "choice");
        question.put("instructions", instructions);
        question.put("criteria", options);
        Map<String, Object> body = new LinkedHashMap<>();
        if (model != null && !model.isBlank()) {
            body.put("model", model);
        }
        body.put("state", state);
        body.put("questions", Map.of(key, question));
        String request = json.writeValueAsString(body);

        RuntimeException last = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                String response = http.post().uri("/v1/systemone")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(String.class);
                return distribution(json.readTree(response == null ? "{}" : response), key, options);
            } catch (RuntimeException ex) {
                last = ex;
                log.debug("System 1 call failed (attempt {}): key={}", attempt + 1, key, ex);
            }
        }
        throw new SystemOneException("System 1 unavailable: " + last.getMessage(), last);
    }

    /** Finds this question's answer in the reply and turns it into a probability per option. */
    Map<String, Double> distribution(JsonNode root, String key, Map<String, String> options) {
        JsonNode node = null;
        for (String container : new String[] {"answers", "results", "questions", "outputs"}) {
            JsonNode c = root.get(container);
            if (c != null && c.get(key) != null) {
                node = c.get(key);
                break;
            }
        }
        if (node == null) {
            node = root.get(key) != null ? root.get(key) : root;
        }

        Map<String, Double> probabilities = new LinkedHashMap<>();
        for (String field : new String[] {"probabilities", "distribution", "probs", "scores", "options"}) {
            JsonNode map = node.get(field);
            if (map != null && map.isObject()) {
                for (Map.Entry<String, JsonNode> e : map.properties()) {
                    String option = match(e.getKey(), options);
                    if (option != null && e.getValue().isNumber()) {
                        probabilities.merge(option, e.getValue().asDouble(), Double::sum);
                    }
                }
                if (!probabilities.isEmpty()) {
                    return normalize(probabilities, options);
                }
            }
        }
        for (String field : new String[] {"answer", "choice", "label", "value"}) {
            JsonNode answer = node.get(field);
            if (answer != null && answer.isString()) {
                String option = match(answer.asString(), options);
                if (option != null) {
                    double confidence = 1.0;
                    for (String c : new String[] {"confidence", "probability", "p"}) {
                        if (node.get(c) != null && node.get(c).isNumber()) {
                            confidence = node.get(c).asDouble();
                        }
                    }
                    probabilities.put(option, confidence);
                    double rest = (1.0 - confidence) / Math.max(1, options.size() - 1);
                    options.keySet().forEach(o -> probabilities.putIfAbsent(o, rest));
                    return normalize(probabilities, options);
                }
            }
        }
        throw new SystemOneException("System 1 reply has no answer for " + key, null);
    }

    private static String match(String raw, Map<String, String> options) {
        String wanted = raw.strip();
        for (String option : options.keySet()) {
            if (option.equalsIgnoreCase(wanted)) {
                return option;
            }
        }
        return null;
    }

    private static Map<String, Double> normalize(Map<String, Double> raw, Map<String, String> options) {
        double sum = raw.values().stream().mapToDouble(v -> Math.max(0, v)).sum();
        Map<String, Double> result = new LinkedHashMap<>();
        for (String option : options.keySet()) {
            double p = Math.max(0, raw.getOrDefault(option, 0.0));
            result.put(option, sum > 0 ? p / sum : 1.0 / options.size());
        }
        return result;
    }

    public static class SystemOneException extends RuntimeException {
        public SystemOneException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
