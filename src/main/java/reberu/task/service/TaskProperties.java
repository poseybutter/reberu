package reberu.task.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("reberu.task")
public record TaskProperties(int maxItems) {

    public TaskProperties {
        if (maxItems < 1 || maxItems > 1000) {
            throw new IllegalStateException("업무 세부 항목 상한 값 오류(1~1000 필요)");
        }
    }

}
