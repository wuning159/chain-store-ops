package cn.chainstore.ops.identity;

import java.io.Serializable;
import org.apache.ibatis.annotations.AutomapConstructor;

public record Account(String id, String organizationId, String storeId, String username, String displayName, Role role,
                      boolean enabled, boolean canManage, boolean mustChangePassword, long sessionVersion, String groupId)
        implements Serializable {
    @AutomapConstructor
    public Account {}

    public Account(String id, String organizationId, String storeId, String username, String displayName, Role role,
                   boolean enabled, boolean canManage, boolean mustChangePassword, long sessionVersion) {
        this(id, organizationId, storeId, username, displayName, role, enabled, canManage, mustChangePassword, sessionVersion, null);
    }

    public Account(String id, String organizationId, String storeId, String username, String displayName, Role role) {
        this(id, organizationId, storeId, username, displayName, role, true, false, false, 0, null);
    }
}
