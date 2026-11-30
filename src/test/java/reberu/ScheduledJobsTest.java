package reberu;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.platform.commons.support.ReflectionSupport;
import org.springframework.scheduling.annotation.Scheduled;

class ScheduledJobsTest {

    private static final Path CHECKLIST = Path.of("docs/operations/release-checklist.md");
    private static final Pattern ROW = Pattern.compile("^\\| `([A-Z][A-Za-z0-9]*\\.[a-z][A-Za-z0-9]*)` \\|.*\\|.*\\|$");

    @Test
    @DisplayName("SEC-AUTHZ-14: 점검표의 주기 작업 표와 코드의 @Scheduled 메서드 일치")
    void checklistListsEveryScheduledJob() throws IOException {
        List<String> scheduled = new ArrayList<>();
        for (Class<?> type : ReflectionSupport.findAllClassesInPackage("reberu", candidate -> true, name -> true)) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.isAnnotationPresent(Scheduled.class)) {
                    scheduled.add(type.getSimpleName() + "." + method.getName());
                }
            }
        }

        assertThat(scheduled).isNotEmpty();
        assertThat(documented()).containsExactlyInAnyOrderElementsOf(scheduled);
    }

    private static List<String> documented() throws IOException {
        List<String> jobs = new ArrayList<>();
        boolean inSection = false;
        for (String line : Files.readAllLines(CHECKLIST, StandardCharsets.UTF_8)) {
            if (line.startsWith("### ")) {
                inSection = line.equals("### 1.5 주기 작업");
                continue;
            }
            Matcher row = ROW.matcher(line);
            if (inSection && row.matches()) {
                jobs.add(row.group(1));
            }
        }
        return jobs;
    }

}
