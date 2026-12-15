package reberu.attendance.service;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("reberu.attendance")
public record AttendanceProperties(List<Integer> streakThresholds) {

    public AttendanceProperties {
        if (streakThresholds == null || streakThresholds.isEmpty()) {
            throw new IllegalStateException("연속 출석 문턱 값 오류(하나 이상 필요)");
        }
        for (int i = 0; i < streakThresholds.size(); i++) {
            Integer threshold = streakThresholds.get(i);
            if (threshold == null || threshold < 2 || (i > 0 && threshold <= streakThresholds.get(i - 1))) {
                throw new IllegalStateException("연속 출석 문턱 값 오류(2 이상, 커지는 순서 필요)");
            }
        }
        streakThresholds = List.copyOf(streakThresholds);
    }

}
