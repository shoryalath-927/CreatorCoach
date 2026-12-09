package com.creatorcoach.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** HTTP client for the Python render worker (render-worker/app/main.py). */
@Component
public class WorkerClient {

    /** Worker job as reported by GET /jobs/{id}. */
    public record WorkerJob(String id, String type, String status, Integer progress, JsonNode result,
                            JsonNode warnings, String error) {}

    public record Upload(String fileId, double duration) {}

    private final RestClient http;
    private final ObjectMapper json;

    public WorkerClient(RestClient.Builder builder, StudioProperties props, ObjectMapper json) {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofSeconds(3));
        rf.setReadTimeout(Duration.ofSeconds(90));
        this.http = builder.clone()
                .baseUrl(props.workerUrl())
                .requestFactory(rf)
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> {
                    String detail = readDetail(res.getBody());
                    if (res.getStatusCode().is4xxClientError()) {
                        throw new IllegalArgumentException(detail);
                    }
                    throw new WorkerUnavailableException("Render worker error: " + detail);
                })
                .build();
        this.json = json;
    }

    public JsonNode templates() {
        return call(() -> http.get().uri("/templates").retrieve().body(JsonNode.class));
    }

    /** Validates a storyboard; returns {ok, duration, scenes:[{start,duration,type}]}. Throws IllegalArgumentException with the problem. */
    public JsonNode validate(JsonNode storyboard) {
        return call(() -> http.post().uri("/validate").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storyboard", storyboard)).retrieve().body(JsonNode.class));
    }

    public byte[] preview(JsonNode storyboard, int scene, double t) {
        return call(() -> http.post().uri("/preview").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storyboard", storyboard, "scene", scene, "t", t)).retrieve().body(byte[].class));
    }

    public WorkerJob render(JsonNode storyboard) {
        return call(() -> http.post().uri("/render").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storyboard", storyboard)).retrieve().body(WorkerJob.class));
    }

    public WorkerJob voiceOnFile(String sourceFileId, double sourceDuration,
                                 List<Map<String, Object>> lines, Map<String, Object> voice, boolean captions) {
        ObjectNode body = json.createObjectNode();
        body.put("source_file_id", sourceFileId);
        body.put("source_duration", sourceDuration);
        body.set("lines", json.valueToTree(lines));
        body.set("voice", json.valueToTree(voice));
        body.put("captions", captions);
        return call(() -> http.post().uri("/voice").contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().body(WorkerJob.class));
    }

    public WorkerJob voice(String renderJobId, List<Map<String, Object>> lines, Map<String, Object> voice,
                           boolean captions) {
        ObjectNode body = json.createObjectNode();
        body.put("render_job_id", renderJobId);
        body.set("lines", json.valueToTree(lines));
        body.set("voice", json.valueToTree(voice));
        body.put("captions", captions);
        return call(() -> http.post().uri("/voice").contentType(MediaType.APPLICATION_JSON)
                .body(body).retrieve().body(WorkerJob.class));
    }

    public WorkerJob job(String workerJobId) {
        return call(() -> http.get().uri("/jobs/{id}", workerJobId).retrieve().body(WorkerJob.class));
    }

    public Upload uploadVideo(byte[] data, String filename) {
        var parts = new LinkedMultiValueMap<String, Object>();
        parts.add("file", new ByteArrayResource(data) {
            @Override
            public String getFilename() { return filename; }
        });
        JsonNode res = call(() -> http.post().uri("/video-uploads").contentType(MediaType.MULTIPART_FORM_DATA)
                .body(parts).retrieve().body(JsonNode.class));
        return new Upload(res.path("file_id").asText(), res.path("duration").asDouble());
    }

    public Upload upload(byte[] data, String filename) {
        var parts = new LinkedMultiValueMap<String, Object>();
        parts.add("file", new ByteArrayResource(data) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        JsonNode res = call(() -> http.post().uri("/uploads").contentType(MediaType.MULTIPART_FORM_DATA)
                .body(parts).retrieve().body(JsonNode.class));
        return new Upload(res.path("file_id").asText(), res.path("duration").asDouble());
    }

    /** Streams a worker file to the browser, passing Range through so the video player can seek. */
    public void streamFile(String fileId, String range, String downloadName, HttpServletResponse out) {
        call(() -> http.get().uri("/files/{id}", fileId)
                .headers(h -> {
                    if (range != null) h.set(HttpHeaders.RANGE, range);
                })
                .exchange((req, res) -> {
                    if (res.getStatusCode().isError()) {
                        if (res.getStatusCode().value() == 404) {
                            throw new IllegalStateException("That file is no longer on the render worker; render again");
                        }
                        throw new WorkerUnavailableException("Render worker error: " + readDetail(res.getBody()));
                    }
                    out.setStatus(res.getStatusCode().value());
                    for (String h : List.of(HttpHeaders.CONTENT_TYPE, HttpHeaders.CONTENT_LENGTH,
                            HttpHeaders.CONTENT_RANGE, HttpHeaders.ACCEPT_RANGES)) {
                        String v = res.getHeaders().getFirst(h);
                        if (v != null) out.setHeader(h, v);
                    }
                    if (downloadName != null) {
                        out.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + downloadName + "\"");
                    }
                    try (InputStream in = res.getBody()) {
                        in.transferTo(out.getOutputStream());
                    }
                    return null;
                }));
    }

    private String readDetail(InputStream body) {
        try {
            JsonNode n = json.readTree(body);
            JsonNode d = n == null ? null : n.get("detail");
            if (d == null) return "unknown error";
            return d.isTextual() ? d.asText() : d.toString();
        } catch (IOException e) {
            return "unreadable error response";
        }
    }

    private <T> T call(java.util.function.Supplier<T> fn) {
        try {
            return fn.get();
        } catch (ResourceAccessException e) {
            throw new WorkerUnavailableException(
                    "Render worker is not reachable. Start it with render-worker/run.sh (see README).");
        }
    }

    public static class WorkerUnavailableException extends RuntimeException {
        public WorkerUnavailableException(String message) {
            super(message);
        }
    }
}
