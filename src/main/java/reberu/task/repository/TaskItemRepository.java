package reberu.task.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.Repository;
import reberu.task.entity.TaskItem;

public interface TaskItemRepository extends Repository<TaskItem, UUID> {

    <S extends TaskItem> List<S> saveAll(Iterable<S> items);

    void flush();

    List<TaskItem> findByTeamIdAndTaskIdAndDeletedAtIsNullOrderBySortOrder(UUID teamId, UUID taskId);

}
