package cn.chainstore.ops.identity;

import java.time.LocalTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface AdminMapper {
    @Select("""
        SELECT EXISTS (
            SELECT 1 FROM inspection_plan_rounds r JOIN closing_plans p ON p.id = r.plan_id
            CROSS JOIN (SELECT CAST(#{cutoff} AS time) AS boundary) b
            WHERE p.store_id = #{storeId}
              AND (p.ends_before IS NULL OR p.ends_before > GREATEST(p.starts_on, p.generated_through + 1))
              AND (
                (r.starts_at < r.ends_at AND b.boundary > r.starts_at AND b.boundary < r.ends_at)
                OR (r.starts_at > r.ends_at AND (b.boundary > r.starts_at OR b.boundary < r.ends_at))
              )
        )
        """)
    boolean splitsUpcomingInspectionRound(@Param("storeId") String storeId, @Param("cutoff") LocalTime cutoff);

    @Select("""
        SELECT id, organization_id, store_id, username, display_name, role, enabled, can_manage,
               must_change_password, session_version, group_id
        FROM accounts WHERE organization_id = #{organizationId} ORDER BY display_name, id
        """)
    List<Account> users(String organizationId);

    @Select("""
        SELECT EXISTS (
            SELECT 1 FROM store_groups WHERE organization_id = #{organizationId} AND name = #{name} AND id <> #{id}
        )
        """)
    boolean groupNameTaken(@Param("organizationId") String organizationId, @Param("id") String id, @Param("name") String name);

    @Select("SELECT group_id FROM store_group_members WHERE store_id = #{storeId}")
    String groupOfStore(String storeId);

    @Insert("INSERT INTO store_groups (id, organization_id, name) VALUES (#{id}, #{organizationId}, #{name})")
    void insertGroup(@Param("organizationId") String organizationId, @Param("id") String id, @Param("name") String name);

    @Update("UPDATE store_groups SET name = #{name} WHERE organization_id = #{organizationId} AND id = #{id}")
    void renameGroup(@Param("organizationId") String organizationId, @Param("id") String id, @Param("name") String name);

    @Delete("DELETE FROM store_group_members WHERE group_id = #{id}")
    void clearGroup(String id);

    @Insert("""
        INSERT INTO store_group_members (store_id, group_id, organization_id)
        VALUES (#{storeId}, #{groupId}, #{organizationId})
        """)
    void assignStoreGroup(@Param("organizationId") String organizationId, @Param("groupId") String groupId,
                          @Param("storeId") String storeId);

    @Select("""
        SELECT h.id, h.store_id, h.name, h.starts_at, h.ends_at
        FROM store_shifts h JOIN stores s ON s.id = h.store_id
        WHERE s.organization_id = #{organizationId}
        ORDER BY h.name, h.id
        """)
    List<Shift> shifts(String organizationId);

    @Select("""
        SELECT m.account_id, m.shift_id FROM staff_shifts m JOIN accounts a ON a.id = m.account_id
        WHERE a.organization_id = #{organizationId} ORDER BY m.shift_id
        """)
    List<ShiftAssignment> assignments(String organizationId);

    @Insert("""
        INSERT INTO store_shifts (id, store_id, name, starts_at, ends_at)
        VALUES (#{id}, #{storeId}, #{name}, #{startsAt}, #{endsAt})
        """)
    void insertShift(Shift shift);

    @Update("""
        UPDATE store_shifts SET name = #{name}, starts_at = #{startsAt}, ends_at = #{endsAt}
        WHERE id = #{id} AND store_id = #{storeId}
        """)
    int updateShift(Shift shift);

    @Insert("""
        INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash,
                              can_manage, must_change_password, group_id)
        VALUES (#{user.id}, #{user.organizationId}, #{user.storeId}, #{user.username}, #{user.displayName},
                #{user.role}, #{passwordHash}, #{user.canManage}, true, #{user.groupId})
        ON CONFLICT (username) DO NOTHING
        """)
    int insertUser(@Param("user") Account user, @Param("passwordHash") String passwordHash);

    @Update("""
        UPDATE accounts SET store_id = #{user.storeId}, display_name = #{user.displayName}, role = #{user.role},
            enabled = #{user.enabled}, can_manage = #{user.canManage}, group_id = #{user.groupId},
            session_version = session_version + #{versionChange}
        WHERE id = #{user.id} AND organization_id = #{user.organizationId}
        """)
    void updateUser(@Param("user") Account user, @Param("versionChange") int versionChange);

    @Update("""
        UPDATE accounts SET password_hash = #{passwordHash}, must_change_password = true,
            session_version = session_version + 1
        WHERE id = #{id} AND organization_id = #{organizationId}
        """)
    void resetPassword(@Param("id") String id, @Param("organizationId") String organizationId,
                       @Param("passwordHash") String passwordHash);

    @Delete("DELETE FROM staff_shifts WHERE account_id = #{accountId}")
    void deleteAssignments(String accountId);

    @Select("SELECT shift_id FROM staff_shifts WHERE account_id = #{accountId} ORDER BY shift_id")
    List<String> userShiftIds(String accountId);

    @Select("SELECT EXISTS (SELECT 1 FROM issues WHERE assignee_id = #{accountId} AND status <> 'CLOSED')")
    boolean ownsOpenIssue(String accountId);

    @Select("""
        SELECT EXISTS (SELECT 1 FROM issues WHERE store_id = #{storeId} AND status <> 'CLOSED')
            AND NOT EXISTS (
                SELECT 1 FROM accounts WHERE store_id = #{storeId} AND id <> #{id}
                  AND role = 'MANAGER' AND enabled AND NOT must_change_password
            )
        """)
    boolean wouldLeaveOpenIssuesWithoutManager(@Param("storeId") String storeId, @Param("id") String id);

    @Select("""
        SELECT EXISTS (
            SELECT 1 FROM accounts
            WHERE organization_id = #{organizationId} AND can_manage
        )
        """)
    boolean hasAdministrator(String organizationId);

    @Select("""
        SELECT EXISTS (
            SELECT 1 FROM accounts
            WHERE organization_id = #{organizationId} AND can_manage AND enabled AND id <> #{id}
        )
        """)
    boolean hasOtherEnabledAdministrator(@Param("organizationId") String organizationId, @Param("id") String id);

    @Select("""
        SELECT EXISTS (
            SELECT 1 FROM issue_handovers h
            JOIN issues u ON u.id = h.issue_id
            WHERE h.target_shift_id = #{shiftId} AND h.accepted_at IS NULL AND h.cancelled_at IS NULL
              AND u.status = 'AWAITING_ACCEPTANCE'
              AND NOT EXISTS (
                  SELECT 1 FROM staff_shifts m JOIN accounts a ON a.id = m.account_id
                  WHERE m.shift_id = h.target_shift_id AND m.store_id = h.store_id
                    AND a.role = 'STAFF' AND a.enabled AND NOT a.must_change_password AND a.id <> u.assignee_id
              )
        )
        """)
    boolean hasUncoveredHandover(String shiftId);

    record ShiftAssignment(String accountId, String shiftId) {}
}
