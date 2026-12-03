package reberu.project.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("reberu.project")
public record ProjectProperties(int maxMembers) {

    public ProjectProperties {
        if (maxMembers < 1 || maxMembers > 1000) {
            throw new IllegalStateException("프로젝트 멤버 상한 값 오류(1~1000 필요)");
        }
    }

}
