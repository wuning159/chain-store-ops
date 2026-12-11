package cn.chainstore.ops.identity;

import java.util.List;

public record StoreGroup(String id, String name, List<String> storeIds) {}
