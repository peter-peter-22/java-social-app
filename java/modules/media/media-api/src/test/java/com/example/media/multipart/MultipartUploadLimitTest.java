package com.example.media.multipart;

import com.example.media.api.web.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the servlet multipart contract behind the intake limits on a real embedded server, not
 * through MockMvc's pre-built mock multipart request. The parser counts the bytes it actually
 * receives: an oversized chunked body (no Content-Length at all) is rejected too. The production
 * limits are in {@code application.yaml}; small limits keep this test cheap.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = MultipartUploadLimitTest.ProbeApplication.class,
        properties = {
                "spring.servlet.multipart.max-file-size=8B",
                "spring.servlet.multipart.max-request-size=1KB",
                "spring.servlet.multipart.file-size-threshold=1B",
                "spring.liquibase.enabled=false",
                "spring.jpa.hibernate.ddl-auto=none"
        })
class MultipartUploadLimitTest {
    private static final String BOUNDARY = "media-test-boundary";
    private static final String HEADER = "--" + BOUNDARY + "\r\n"
            + "Content-Disposition: form-data; name=\"file\"; filename=\"probe.bin\"\r\n"
            + "Content-Type: application/octet-stream\r\n\r\n";
    private static final String FOOTER = "\r\n--" + BOUNDARY + "--\r\n";

    @LocalServerPort
    int port;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void aFileAtTheLimitIsAccepted() throws Exception {
        var response = send(body(8), false);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("8");
    }

    @Test
    void anOversizedFileIsRejectedByTheMultipartParser() throws Exception {
        var response = send(body(9), false);

        assertThat(response.statusCode()).isEqualTo(413);
    }

    @Test
    void anOversizedChunkedBodyIsRejectedWithoutTrustingContentLength() throws Exception {
        var response = send(body(9), true);

        assertThat(response.statusCode()).isEqualTo(413);
    }

    private HttpResponse<String> send(byte[] body, boolean chunked) throws Exception {
        var request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/probe/upload"))
                .header("Content-Type", MediaType.MULTIPART_FORM_DATA_VALUE + "; boundary=" + BOUNDARY)
                .POST(chunked
                        ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))
                        : HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] body(int fileBytes) throws Exception {
        var body = new ByteArrayOutputStream();
        body.write(HEADER.getBytes(StandardCharsets.US_ASCII));
        body.write(new byte[fileBytes]);
        body.write(FOOTER.getBytes(StandardCharsets.US_ASCII));
        return body.toByteArray();
    }

    /** The smallest web application that exposes the multipart argument resolver and the advice. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({ProbeController.class, ApiExceptionHandler.class})
    static class ProbeApplication {
    }

    @RestController
    static class ProbeController {
        @PostMapping(path = "/probe/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        ResponseEntity<String> upload(@RequestPart("file") MultipartFile file) {
            return ResponseEntity.ok(Long.toString(file.getSize()));
        }
    }
}
