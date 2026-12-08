package reberu.task.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.Repository;
import reberu.task.entity.TaskLabelLink;

public interface TaskLabelLinkRepository extends Repository<TaskLabelLink, UUID> {

    <S extends TaskLabelLink> List<S> saveAll(Iterable<S> links);

    void deleteAll(Iterable<? extends TaskLabelLink> links);

    void flush();

    List<TaskLabelLink> findByTeamIdAndTaskId(UUID teamId, UUID taskId);

}
