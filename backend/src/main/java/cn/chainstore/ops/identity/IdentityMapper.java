package cn.chainstore.ops.identity;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.AutomapConstructor;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
interface IdentityMapper extends BaseMapper<Store> {
    @Select("""
            SELECT id, organization_id, store_id, username, display_name, role, password_hash,
                   enabled, can_manage, must_change_password, session_version
            FROM accounts WHERE username = #{username}
            """)
    Credentials findCredentials(@Param("username") String username);

    @Select("""
            SELECT id, organization_id, store_id, username, display_name, role,
                   enabled, can_manage, must_change_password, session_version
            FROM accounts WHERE id = #{id}
            """)
    Account findAccount(@Param("id") String id);

    @Select("SELECT id FROM organizations WHERE id = #{organizationId} FOR SHARE")
    String lockOrganizationForBusiness(@Param("organizationId") String organizationId);

    @Select("SELECT id FROM organizations WHERE id = #{organizationId} FOR UPDATE")
    String lockOrganizationForWrite(@Param("organizationId") String organizationId);

    @Update("""
            UPDATE accounts
            SET password_hash = #{hash}, must_change_password = false, session_version = session_version + 1
            WHERE id = #{id} AND enabled AND session_version = #{version}
            """)
    int changePassword(@Param("id") String id, @Param("version") long version, @Param("hash") String hash);

    @Select("""
            SELECT id, store_id, name, starts_at, ends_at
            FROM store_shifts WHERE store_id = #{storeId} AND id = #{shiftId}
            """)
    Shift findShift(@Param("storeId") String storeId, @Param("shiftId") String shiftId);

    @Select("""
            SELECT s.id, s.store_id, s.name, s.starts_at, s.ends_at
            FROM store_shifts s
            WHERE s.store_id = #{storeId} AND s.id <> #{currentShiftId}
              AND EXISTS (
                SELECT 1 FROM staff_shifts m JOIN accounts a ON a.id = m.account_id
                WHERE m.store_id = s.store_id AND m.shift_id = s.id
                  AND m.account_id <> #{assigneeId} AND a.role = 'STAFF'
                  AND a.enabled AND NOT a.must_change_password
              )
            ORDER BY s.starts_at, s.id
            """)
    List<Shift> handoverShifts(@Param("storeId") String storeId, @Param("currentShiftId") String currentShiftId,
                               @Param("assigneeId") String assigneeId);

    @Select("""
            SELECT EXISTS (
                SELECT 1 FROM staff_shifts
                WHERE account_id = #{accountId} AND store_id = #{storeId} AND shift_id = #{shiftId}
            )
            """)
    boolean hasShift(@Param("accountId") String accountId, @Param("storeId") String storeId,
                     @Param("shiftId") String shiftId);

    @Insert("INSERT INTO organizations(id, name) VALUES (#{id}, #{name}) ON CONFLICT (id) DO NOTHING")
    void seedOrganization(@Param("id") String id, @Param("name") String name);

    @Insert("""
            INSERT INTO stores(id, organization_id, name, zone_id, business_day_start)
            VALUES (#{id}, #{organizationId}, #{name}, #{zoneId}, #{businessDayStart}) ON CONFLICT (id) DO NOTHING
            """)
    void seedStore(Store store);

    @Insert("""
            INSERT INTO store_shifts(id, store_id, name, starts_at, ends_at)
            VALUES (#{id}, #{storeId}, #{name}, #{startsAt}, #{endsAt}) ON CONFLICT (id) DO NOTHING
            """)
    void seedShift(Shift shift);

    @Insert("""
            INSERT INTO accounts(id, organization_id, store_id, username, display_name, role, password_hash,
                                 enabled, can_manage, must_change_password, session_version)
            VALUES (#{account.id}, #{account.organizationId}, #{account.storeId}, #{account.username},
                    #{account.displayName}, #{account.role}, #{passwordHash}, #{account.enabled},
                    #{account.canManage}, #{account.mustChangePassword}, #{account.sessionVersion})
            ON CONFLICT (id) DO NOTHING
            """)
    void seedAccount(@Param("account") Account account, @Param("passwordHash") String passwordHash);

    @Insert("""
            INSERT INTO staff_shifts(account_id, store_id, shift_id)
            VALUES (#{accountId}, #{storeId}, #{shiftId}) ON CONFLICT (account_id, shift_id) DO NOTHING
            """)
    void seedStaffShift(@Param("accountId") String accountId, @Param("storeId") String storeId,
                        @Param("shiftId") String shiftId);

    record Credentials(String id, String organizationId, String storeId, String username, String displayName,
                       Role role, String passwordHash, boolean enabled, boolean canManage, boolean mustChangePassword,
                       long sessionVersion) {
        @AutomapConstructor
        public Credentials {}

        Credentials(String id, String organizationId, String storeId, String username, String displayName,
                    Role role, String passwordHash) {
            this(id, organizationId, storeId, username, displayName, role, passwordHash, true, false, false, 0);
        }

        Account account() {
            return new Account(id, organizationId, storeId, username, displayName, role, enabled, canManage,
                    mustChangePassword, sessionVersion);
        }
    }
}
