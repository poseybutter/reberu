package reberu.core.support.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.platform.commons.support.HierarchyTraversalMode;
import org.junit.platform.commons.support.ReflectionSupport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import reberu.TestcontainersConfiguration;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RequestLengthLimitTest {

    private static final Map<String, String> SERVICE_CHECKED = Map.ofEntries(
            Map.entry("InvitationRequests.CreateForOrg.emails[]",
                    "reberu.core.tenancy.InvitationTest.rejectsInvalidInput"),
            Map.entry("InvitationRequests.CreateForTeam.emails[]",
                    "reberu.core.tenancy.InvitationTest.rejectsInvalidInput"),
            Map.entry("JobTypeRequests.Defaults.modules[]", "reberu.core.tenancy.JobTypeTest.validatesDefaults"),
            Map.entry("JobTypeRequests.Defaults.taskLabels[]", "reberu.core.tenancy.JobTypeTest.validatesDefaults"),
            Map.entry("JobTypeRequests.Defaults.noticeTitles[]", "reberu.core.tenancy.JobTypeTest.validatesDefaults"),
            Map.entry("TeamSettingsRequests.UpdateSettings.noticeTitles[]",
                    "reberu.core.tenancy.TeamSettingsTest.validatesSettings"),
            Map.entry("SuspendOrgRequest.reason", "reberu.core.tenancy.OperatorTest.rejectsBadTargetsAndReasons"),
            Map.entry("HolidayRequests.Create.name", "reberu.core.calendar.HolidayTest.validatesHoliday"),
            Map.entry("HolidayRequests.Rename.name", "reberu.core.calendar.HolidayTest.renamesHoliday"),
            Map.entry("ProjectRequests.Create.name", "reberu.project.ProjectTest.validatesProject"),
            Map.entry("ProjectRequests.Create.description", "reberu.project.ProjectTest.validatesProject"),
            Map.entry("ProjectRequests.Update.name", "reberu.project.ProjectTest.updatesProject"),
            Map.entry("ProjectRequests.Update.description", "reberu.project.ProjectTest.updatesProject"),
            Map.entry("ProjectRequests.FieldValue.value", "reberu.project.ProjectTest.validatesFieldValues"),
            Map.entry("TaskRequests.Create.title", "reberu.task.TaskTest.validatesTask"),
            Map.entry("TaskRequests.Create.description", "reberu.task.TaskTest.validatesTask"),
            Map.entry("TaskRequests.Update.title", "reberu.task.TaskTest.updatesTask"),
            Map.entry("TaskRequests.Update.description", "reberu.task.TaskTest.updatesTask"),
            Map.entry("TaskRequests.Item.content", "reberu.task.TaskTest.validatesItems"),
            Map.entry("TaskRequests.FieldValue.value", "reberu.task.TaskTest.validatesFieldValues"),
            Map.entry("TodoRequests.Create.content", "reberu.todo.TodoTest.validatesContent"),
            Map.entry("TodoRequests.Update.content", "reberu.todo.TodoTest.updatesWithVersion"),
            Map.entry("InviteLinkRedeemController.RedeemRequest.token",
                    "reberu.core.tenancy.InviteLinkRedeemTest.everyFailureLooksTheSame"));

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlerMapping;

    @Test
    @DisplayName("T-INPUT-LIMIT·SEC-INPUT-01: 요청 본문의 모든 문자열에 @Size 상한 또는 서비스 검사, 제약이 있는 본문은 @Valid")
    void everyRequestStringHasLimit() {
        List<String> violations = new ArrayList<>();
        Set<String> serviceChecked = new TreeSet<>();
        for (HandlerMethod handler : handlerMapping.getHandlerMethods().values()) {
            for (Parameter parameter : handler.getMethod().getParameters()) {
                if (!parameter.isAnnotationPresent(RequestBody.class)) {
                    continue;
                }
                if (constrained(parameter.getType(), new HashSet<>()) && !parameter.isAnnotationPresent(Valid.class)) {
                    violations.add(handler.getBeanType().getSimpleName() + "." + handler.getMethod().getName()
                            + ": @Valid 없음");
                }
                inspect(parameter.getAnnotatedType(), parameter, name(parameter.getType()), violations,
                        serviceChecked, new HashSet<>());
            }
        }

        assertThat(serviceChecked).as("서비스 검사 목록의 필드가 모두 요청 본문에 있음")
                .containsExactlyInAnyOrderElementsOf(SERVICE_CHECKED.keySet());
        assertThat(violations).as("길이 상한 없는 문자열 또는 검사가 돌지 않는 본문").isEmpty();
    }

    @Test
    @DisplayName("SEC-INPUT-01: 서비스 검사 목록의 테스트가 실제 @Test")
    void serviceChecksNameRealTests() {
        for (String test : Set.copyOf(SERVICE_CHECKED.values())) {
            int dot = test.lastIndexOf('.');
            Class<?> type = ReflectionSupport.tryToLoadClass(test.substring(0, dot)).toOptional().orElse(null);
            assertThat(type).as(test).isNotNull();
            assertThat(ReflectionSupport.findMethods(type, method -> method.getName().equals(test.substring(dot + 1))
                    && method.isAnnotationPresent(Test.class),
                    HierarchyTraversalMode.TOP_DOWN)).as(test).isNotEmpty();
        }
    }

    private static void inspect(AnnotatedType type, AnnotatedElement holder, String path, List<String> violations,
            Set<String> serviceChecked, Set<Class<?>> visiting) {
        Class<?> raw = raw(type);
        if (raw == String.class) {
            if (SERVICE_CHECKED.containsKey(path)) {
                serviceChecked.add(path);
                if (size(type, holder) != null) {
                    violations.add(path + ": @Size가 있으니 서비스 검사 목록에서 빼기");
                }
            }
            else if (size(type, holder) == null) {
                violations.add(path + ": @Size(max) 없음");
            }
            return;
        }
        if (Collection.class.isAssignableFrom(raw) && type instanceof AnnotatedParameterizedType parameterized) {
            AnnotatedType element = parameterized.getAnnotatedActualTypeArguments()[0];
            if (constrained(raw(element), new HashSet<>()) && !element.isAnnotationPresent(Valid.class)) {
                violations.add(path + "[]: @Valid 없음");
            }
            inspect(element, element, path + "[]", violations, serviceChecked, visiting);
            return;
        }
        if (!raw.isRecord() || !visiting.add(raw)) {
            return;
        }
        for (RecordComponent component : raw.getRecordComponents()) {
            AnnotatedElement field = field(raw, component);
            if (component.getType().isRecord() && constrained(component.getType(), new HashSet<>())
                    && !field.isAnnotationPresent(Valid.class)) {
                violations.add(path + "." + component.getName() + ": @Valid 없음");
            }
            inspect(component.getAnnotatedType(), field, name(raw) + "." + component.getName(), violations,
                    serviceChecked, visiting);
        }
        visiting.remove(raw);
    }

    private static boolean constrained(Class<?> type, Set<Class<?>> visiting) {
        if (!type.isRecord() || !visiting.add(type)) {
            return false;
        }
        for (RecordComponent component : type.getRecordComponents()) {
            if (hasConstraint(field(type, component).getAnnotations())
                    || hasConstraint(component.getAnnotatedType().getAnnotations())
                    || constrained(component.getType(), visiting)) {
                return true;
            }
            if (component.getAnnotatedType() instanceof AnnotatedParameterizedType parameterized
                    && constrainedElement(parameterized.getAnnotatedActualTypeArguments()[0], visiting)) {
                return true;
            }
        }
        return false;
    }

    private static boolean constrainedElement(AnnotatedType element, Set<Class<?>> visiting) {
        if (hasConstraint(element.getAnnotations()) || constrained(raw(element), visiting)) {
            return true;
        }
        return element instanceof AnnotatedParameterizedType parameterized
                && constrainedElement(parameterized.getAnnotatedActualTypeArguments()[0], visiting);
    }

    private static boolean hasConstraint(Annotation[] annotations) {
        for (Annotation annotation : annotations) {
            if (annotation.annotationType().getPackageName().equals("jakarta.validation.constraints")) {
                return true;
            }
        }
        return false;
    }

    private static Size size(AnnotatedType type, AnnotatedElement holder) {
        Size size = type.getAnnotation(Size.class);
        if (size == null) {
            size = holder.getAnnotation(Size.class);
        }
        return size == null || size.max() == Integer.MAX_VALUE ? null : size;
    }

    private static AnnotatedElement field(Class<?> record, RecordComponent component) {
        try {
            return record.getDeclaredField(component.getName());
        }
        catch (NoSuchFieldException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String name(Class<?> type) {
        return type.getName().substring(type.getPackageName().length() + 1).replace('$', '.');
    }

    private static Class<?> raw(AnnotatedType type) {
        return type.getType() instanceof Class<?> plain ? plain
                : (Class<?>) ((ParameterizedType) type.getType()).getRawType();
    }

}
