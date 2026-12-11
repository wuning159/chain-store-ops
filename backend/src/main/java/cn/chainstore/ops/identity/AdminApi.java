package cn.chainstore.ops.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalTime;
import java.util.List;

final class AdminApi {
    static final String USERNAME_PATTERN = "[A-Za-z0-9_.-]{3,40}";
    static final String USERNAME_MESSAGE = "账号须为 3 至 40 位字母、数字、点、下划线或短横线";
    static final int MAX_NAME_LENGTH = 100;

    private AdminApi() {}

    record Overview(List<Store> stores, List<Shift> shifts, List<UserView> users, List<StoreGroup> groups) {}

    record UserView(String id, String username, String displayName, Role role, String storeId,
                    List<String> shiftIds, boolean enabled, boolean canManage, String groupId) {}

    record GroupInput(@NotBlank(message = "请输入片区名称") @Size(max = MAX_NAME_LENGTH) String name,
                      @NotNull List<@NotBlank @Size(max = 64) String> storeIds) {}

    record StoreInput(@NotBlank(message = "请输入门店名称") @Size(max = MAX_NAME_LENGTH) String name,
                      @NotBlank(message = "请选择门店时区") @Size(max = MAX_NAME_LENGTH) String zoneId,
                      @NotNull(message = "请设置营业日切换时间") LocalTime businessDayStart) {}

    record ShiftInput(@NotBlank(message = "请输入班次名称") @Size(max = MAX_NAME_LENGTH) String name,
                      @NotNull(message = "请设置上班时间") LocalTime startsAt,
                      @NotNull(message = "请设置下班时间") LocalTime endsAt) {}

    record CreateUser(@NotBlank @Pattern(regexp = USERNAME_PATTERN, message = USERNAME_MESSAGE) String username,
                      @NotBlank(message = "请输入姓名") @Size(max = MAX_NAME_LENGTH) String displayName,
                      @NotNull(message = "请选择角色") Role role, @Size(max = 64) String storeId,
                      @NotNull @Size(max = 100) List<@NotBlank @Size(max = 64) String> shiftIds,
                      @NotBlank(message = "请输入临时密码") String password, Boolean canManage, @Size(max = 64) String groupId) {}

    record UpdateUser(@NotBlank(message = "请输入姓名") @Size(max = MAX_NAME_LENGTH) String displayName,
                      @NotNull(message = "请选择角色") Role role, @Size(max = 64) String storeId,
                      @NotNull @Size(max = 100) List<@NotBlank @Size(max = 64) String> shiftIds,
                      @NotNull(message = "请选择账号状态") Boolean enabled,
                      @NotNull(message = "请选择是否授予账号管理权限") Boolean canManage, @Size(max = 64) String groupId) {}

    record ResetPassword(@NotBlank(message = "请输入临时密码") String password) {}
}
