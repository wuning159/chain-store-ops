package cn.chainstore.ops.notification;

import static cn.chainstore.ops.common.ApiException.*;
import static cn.chainstore.ops.notification.NotificationApi.*;

import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Role;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.Clock;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class NotificationService {
    private static final int PAGE_SIZE = 30;
    private final NotificationMapper mapper;
    private final IdentityService identity;
    private final Clock clock;

    NotificationService(NotificationMapper mapper, IdentityService identity, Clock clock) {
        this.mapper = mapper;
        this.identity = identity;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Inbox inbox(Account actor, boolean unreadOnly, int page) {
        requireRecipient(actor);
        if (page < 1) {
            throw badRequest("请选择有效页码");
        }
        var rows = mapper.inbox(new Page<>(page, PAGE_SIZE), actor.id(), actor.storeId(), unreadOnly);
        return new Inbox(rows.getRecords(), unreadCount(actor), rows.getTotal(), rows.getCurrent(), PAGE_SIZE);
    }

    long unreadCount(Account actor) {
        requireRecipient(actor);
        return mapper.unreadCount(actor.id(), actor.storeId());
    }

    @Transactional
    public void read(Account actor, long id) {
        requireRecipient(actor);
        identity.requireCurrentBusinessActor(actor);
        if (mapper.read(id, actor.id(), actor.storeId(), clock.instant().atOffset(ZoneOffset.UTC)) != 1) {
            throw notFound("消息不存在");
        }
    }

    @Transactional
    public void readAll(Account actor) {
        requireRecipient(actor);
        identity.requireCurrentBusinessActor(actor);
        mapper.readAll(actor.id(), actor.storeId(), clock.instant().atOffset(ZoneOffset.UTC));
    }

    private static void requireRecipient(Account actor) {
        if (actor.role() != Role.STAFF && actor.role() != Role.MANAGER) {
            throw forbidden("只有门店员工可以查看站内消息");
        }
    }
}
