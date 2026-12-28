package reberu.core.support.web;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

@ConfigurationProperties("reberu.web")
record RequestBodyProperties(DataSize maxRequestBody) {

    private static final DataSize MIN = DataSize.ofKilobytes(1);
    private static final DataSize MAX = DataSize.ofMegabytes(10);

    RequestBodyProperties {
        if (maxRequestBody == null || maxRequestBody.compareTo(MIN) < 0 || maxRequestBody.compareTo(MAX) > 0) {
            throw new IllegalStateException("요청 본문 상한 값 오류(1KB~10MB 필요)");
        }
    }

}
