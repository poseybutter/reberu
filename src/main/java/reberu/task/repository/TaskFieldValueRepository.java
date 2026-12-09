package reberu.task.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.Repository;
import reberu.task.entity.TaskFieldValue;

public interface TaskFieldValueRepository extends Repository<TaskFieldValue, UUID> {

    <S extends TaskFieldValue> List<S> saveAll(Iterable<S> values);

    void deleteAll(Iterable<? extends TaskFieldValue> values);

    void flush();

    List<TaskFieldValue> findByTeamIdAndTaskId(UUID teamId, UUID taskId);

}
