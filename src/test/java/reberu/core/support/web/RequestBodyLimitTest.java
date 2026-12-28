package reberu.core.support.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.Part;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reberu.TestcontainersConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, RequestBodyLimitTest.ProbeConfiguration.class})
class RequestBodyLimitTest {

    private static final int LIMIT = 1024 * 1024;
    private static final String TOO_LARGE = "\"code\":\"PAYLOAD_TOO_LARGE\"";

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Autowired
    BodyAccess access;

    @BeforeEach
    void resetAccess() {
        access.reset();
    }

    @Test
    @DisplayName("T-INPUT-LIMIT·SEC-INPUT-03: Content-Length가 기본 상한 1MB 이하면 처리, 넘으면 413 PAYLOAD_TOO_LARGE")
    void rejectsDeclaredLengthOverLimit() throws Exception {
        HttpResponse<String> atLimit = post("/body-probe", fixed(json(LIMIT)));
        assertThat(atLimit.statusCode()).isEqualTo(200);
        assertThat(atLimit.body()).isEqualTo(String.valueOf(textLength(LIMIT)));

        HttpResponse<String> over = post("/body-probe", fixed(json(LIMIT + 1)));
        assertThat(over.statusCode()).isEqualTo(413);
        assertThat(over.body()).contains(TOO_LARGE);
    }

    @Test
    @DisplayName("SEC-INPUT-03: Content-Length 없는 본문도 1MB 이하면 처리, 읽다가 넘으면 413 PAYLOAD_TOO_LARGE")
    void rejectsChunkedBodyOverLimit() throws Exception {
        HttpResponse<String> atLimit = post("/body-probe", chunked(json(LIMIT)));
        assertThat(atLimit.statusCode()).isEqualTo(200);
        assertThat(atLimit.body()).isEqualTo(String.valueOf(textLength(LIMIT)));

        access.reset();
        HttpResponse<String> over = post("/body-probe", chunked(json(LIMIT + 1)));
        assertThat(over.statusCode()).isEqualTo(413);
        assertThat(over.body()).contains(TOO_LARGE);
        assertThat(access.bytesRead.get()).isPositive();
    }

    @Test
    @DisplayName("SEC-INPUT-03: 상한을 넘는 Content-Length는 로그인 확인 전에 413")
    void rejectsBeforeAuthentication() throws Exception {
        String path = "/api/teams/" + UUID.randomUUID() + "/tasks";

        assertThat(post(path, fixed(json(100))).statusCode()).isEqualTo(401);
        HttpResponse<String> over = post(path, fixed(json(LIMIT + 1)));
        assertThat(over.statusCode()).isEqualTo(413);
        assertThat(over.body()).contains(TOO_LARGE);
    }

    @Test
    @DisplayName("SEC-INPUT-03: Content-Length 없는 폼·멀티파트 본문은 크기와 관계없이 400")
    void rejectsChunkedFormAndMultipart() throws Exception {
        String path = "/api/teams/" + UUID.randomUUID() + "/tasks";
        byte[] body = "a=1".getBytes(StandardCharsets.UTF_8);

        for (String type : new String[] {
                MediaType.APPLICATION_FORM_URLENCODED_VALUE,
                "Application/X-WWW-Form-Urlencoded; charset=UTF-8",
                "multipart/form-data; boundary=x",
                "multipart/mixed; boundary=x"}) {
            HttpResponse<String> response = post(path, type, chunked(body));
            assertThat(response.statusCode()).as(type).isEqualTo(400);
            assertThat(response.body()).as(type).contains("\"code\":\"INVALID_REQUEST\"");
        }
        assertThat(post(path, MediaType.APPLICATION_FORM_URLENCODED_VALUE, fixed(body)).statusCode()).isNotEqualTo(400);
    }

    @Test
    @DisplayName("SEC-INPUT-03: 거부한 멀티파트 본문은 오류 처리에서도 파싱 안 함")
    void doesNotParseRejectedMultipart() throws Exception {
        String path = "/api/teams/" + UUID.randomUUID() + "/tasks";
        byte[] body = ("--x\r\nContent-Disposition: form-data; name=\"f\"; filename=\"f\"\r\n\r\n"
                + "a".repeat(LIMIT + 1) + "\r\n--x--\r\n").getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> response = post(path, "multipart/form-data; boundary=x", chunked(body));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(access.partCalls).hasValue(0);
        assertThat(access.bytesRead).hasValue(0);
    }

    @Test
    @DisplayName("SEC-INPUT-03: 413 응답에도 보안 헤더 포함")
    void keepsSecurityHeadersOnRejection() throws Exception {
        HttpResponse<String> over = post("/body-probe", fixed(json(LIMIT + 1)));

        assertThat(over.statusCode()).isEqualTo(413);
        for (String header : new String[] {
                "Strict-Transport-Security", "X-Frame-Options", "Content-Security-Policy",
                "X-Content-Type-Options", "Referrer-Policy", "Permissions-Policy"}) {
            assertThat(over.headers().firstValue(header)).as(header).isPresent();
        }
    }

    @Test
    @DisplayName("SEC-INPUT-03: 로그인하지 않은 Content-Length 없는 초과 본문은 읽지 않고 401")
    void leavesChunkedBodyUnreadBeforeAuthentication() throws Exception {
        String path = "/api/teams/" + UUID.randomUUID() + "/tasks";

        assertThat(post(path, chunked(json(LIMIT + 1))).statusCode()).isEqualTo(401);
        assertThat(access.bytesRead).hasValue(0);
    }

    private HttpResponse<String> post(String path, BodyPublisher body) throws Exception {
        return post(path, MediaType.APPLICATION_JSON_VALUE, body);
    }

    private HttpResponse<String> post(String path, String contentType, BodyPublisher body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.CONTENT_TYPE, contentType)
                .POST(body)
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] json(int totalBytes) {
        return ("{\"text\":\"" + "a".repeat(textLength(totalBytes)) + "\"}").getBytes(StandardCharsets.UTF_8);
    }

    private static int textLength(int totalBytes) {
        return totalBytes - "{\"text\":\"\"}".length();
    }

    private static BodyPublisher fixed(byte[] body) {
        return HttpRequest.BodyPublishers.ofByteArray(body);
    }

    private static BodyPublisher chunked(byte[] body) {
        return HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {

        @Bean
        @Order(Ordered.HIGHEST_PRECEDENCE)
        SecurityFilterChain bodyProbeChain(HttpSecurity http) throws Exception {
            http.securityMatcher("/body-probe")
                    .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                    .csrf(AbstractHttpConfigurer::disable);
            return http.build();
        }

        @Bean
        BodyAccess bodyAccess() {
            return new BodyAccess();
        }

        @Bean
        FilterRegistrationBean<Filter> bodyAccessFilter(BodyAccess access) {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, response, chain) ->
                    chain.doFilter(new RecordingRequest((HttpServletRequest) request, access), response));
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
            return registration;
        }

        @Bean
        ProbeController bodyProbeController() {
            return new ProbeController();
        }

    }

    static class BodyAccess {

        final AtomicInteger bytesRead = new AtomicInteger();
        final AtomicInteger partCalls = new AtomicInteger();

        void reset() {
            bytesRead.set(0);
            partCalls.set(0);
        }

    }

    private static final class RecordingRequest extends HttpServletRequestWrapper {

        private final BodyAccess access;

        RecordingRequest(HttpServletRequest request, BodyAccess access) {
            super(request);
            this.access = access;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            ServletInputStream delegate = super.getInputStream();
            return new ServletInputStream() {

                @Override
                public int read() throws IOException {
                    int value = delegate.read();
                    if (value != -1) {
                        access.bytesRead.incrementAndGet();
                    }
                    return value;
                }

                @Override
                public int read(byte[] buffer, int offset, int length) throws IOException {
                    int count = delegate.read(buffer, offset, length);
                    if (count > 0) {
                        access.bytesRead.addAndGet(count);
                    }
                    return count;
                }

                @Override
                public boolean isFinished() {
                    return delegate.isFinished();
                }

                @Override
                public boolean isReady() {
                    return delegate.isReady();
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    delegate.setReadListener(listener);
                }

            };
        }

        @Override
        public BufferedReader getReader() throws IOException {
            access.bytesRead.incrementAndGet();
            return super.getReader();
        }

        @Override
        public Collection<Part> getParts() throws IOException, ServletException {
            access.partCalls.incrementAndGet();
            return super.getParts();
        }

        @Override
        public Part getPart(String name) throws IOException, ServletException {
            access.partCalls.incrementAndGet();
            return super.getPart(name);
        }

    }

    @RestController
    static class ProbeController {

        @PostMapping("/body-probe")
        int length(@RequestBody Map<String, String> body) {
            return body.get("text").length();
        }

    }

}
