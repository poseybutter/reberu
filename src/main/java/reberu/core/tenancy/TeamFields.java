package reberu.core.tenancy;

import java.util.List;
import java.util.UUID;

public interface TeamFields {

    List<CustomField> fields(UUID teamId, Target target);

    enum Target {
        TASK,
        PROJECT
    }

    enum Kind {
        TEXT,
        MEMO
    }

    record CustomField(UUID id, String label, Kind kind, boolean required, boolean hidden) {
    }

}
