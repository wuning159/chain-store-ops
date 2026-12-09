package cn.chainstore.ops.identity;

import java.time.LocalTime;

public record Shift(String id, String storeId, String name, LocalTime startsAt, LocalTime endsAt) {
}
