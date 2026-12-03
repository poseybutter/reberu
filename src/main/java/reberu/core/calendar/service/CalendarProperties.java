package reberu.core.calendar.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("reberu.calendar")
public record CalendarProperties(int maxHolidaysPerYear) {

    public CalendarProperties {
        if (maxHolidaysPerYear < 1 || maxHolidaysPerYear > 366) {
            throw new IllegalStateException("한 해 휴일 상한 값 오류(1~366 필요)");
        }
    }

}
