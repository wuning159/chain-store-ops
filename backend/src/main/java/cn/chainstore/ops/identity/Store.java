package cn.chainstore.ops.identity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalTime;

@TableName("stores")
public record Store(@TableId(type = IdType.INPUT) String id, String organizationId, String name, String zoneId,
                    LocalTime businessDayStart) {
}
