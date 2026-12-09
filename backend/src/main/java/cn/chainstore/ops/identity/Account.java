package cn.chainstore.ops.identity;

import java.io.Serializable;

public record Account(String id, String organizationId, String storeId, String username, String displayName, Role role)
        implements Serializable {
}
