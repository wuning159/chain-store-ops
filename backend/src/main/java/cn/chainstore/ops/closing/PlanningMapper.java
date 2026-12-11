package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.PlanningApi.*;

import cn.chainstore.ops.closing.ClosingApi.InspectionType;
import cn.chainstore.ops.closing.RoutineRounds.TimeWindow;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface PlanningMapper {
    String GROUP_SCOPE = """
        <if test="groupId != null">
            AND EXISTS (SELECT 1 FROM store_group_members m WHERE m.group_id = #{groupId} AND m.store_id = s.id)
        </if>
        """;

    @Select("""
        <script>
        SELECT sh.id, sh.store_id, sh.name FROM store_shifts sh JOIN stores s ON s.id = sh.store_id
        WHERE s.organization_id = #{organizationId}
        """ + GROUP_SCOPE + """
        ORDER BY sh.store_id, sh.starts_at, sh.id
        </script>
        """)
    List<ShiftOption> shifts(@Param("organizationId") String organizationId, @Param("groupId") String groupId);

    @Select("""
        SELECT t.id, v.title, v.version
        FROM closing_templates t JOIN closing_template_versions v
          ON v.template_id = t.id AND v.version = t.current_version
        WHERE t.organization_id = #{organizationId}
        ORDER BY v.title, t.id
        """)
    List<TemplateHead> templates(String organizationId);

    @Select("""
        SELECT t.id, v.title, v.version
        FROM closing_templates t JOIN closing_template_versions v
          ON v.template_id = t.id AND v.version = COALESCE(#{version,jdbcType=INTEGER}, t.current_version)
        WHERE t.organization_id = #{organizationId} AND t.id = #{id}
        """)
    TemplateHead version(@Param("organizationId") String organizationId, @Param("id") String id,
                         @Param("version") Integer version);

    @Select("""
        SELECT title, area, creates_issue, requires_photo_on_failure, input_type, unit,
               min_value::text AS min_value, max_value::text AS max_value, allow_not_applicable, severity, issue_sla_hours
        FROM closing_template_items
        WHERE template_id = #{id} AND version = #{version}
        ORDER BY position
        """)
    List<TemplateItem> items(@Param("id") String id, @Param("version") int version);

    @Insert("INSERT INTO closing_templates (id, organization_id, current_version) VALUES (#{id}, #{organizationId}, 1)")
    void createTemplate(@Param("id") String id, @Param("organizationId") String organizationId);

    @Update("UPDATE closing_templates SET current_version = #{version} WHERE id = #{id}")
    void updateTemplate(@Param("id") String id, @Param("version") int version);

    @Insert("INSERT INTO closing_template_versions (template_id, version, title) VALUES (#{id}, #{version}, #{title})")
    void createVersion(TemplateHead version);

    @Insert("""
        INSERT INTO closing_template_items (template_id, version, position, title, area, creates_issue,
                                            requires_photo_on_failure, input_type, unit, min_value, max_value,
                                            allow_not_applicable, severity, issue_sla_hours)
        VALUES (#{id}, #{version}, #{position}, #{item.title}, #{item.area}, #{item.createsIssue},
                #{item.requiresPhotoOnFailure}, #{item.inputType}, #{item.unit,jdbcType=VARCHAR},
                CAST(#{item.minValue,jdbcType=VARCHAR} AS inspection_decimal),
                CAST(#{item.maxValue,jdbcType=VARCHAR} AS inspection_decimal), #{item.allowNotApplicable},
                #{item.severity}, #{item.issueSlaHours,jdbcType=INTEGER})
        """)
    void createItem(@Param("id") String id, @Param("version") int version, @Param("position") int position,
                    @Param("item") TemplateItem item);

    String PLAN_VIEW = """
        SELECT p.id, p.store_id, p.shift_id, p.template_id, COALESCE(r.title, p.title) AS title,
            COALESCE(r.template_version, p.template_version) AS version, p.starts_on, p.inspection_type,
            COALESCE(r.effective_on, p.starts_on) AS revision_starts_on, p.ends_before,
            p.frequency, p.weekday_mask, p.month_day, p.generated_through
        FROM closing_plans p JOIN stores s ON s.id = p.store_id
        LEFT JOIN LATERAL (
            SELECT template_version, title, effective_on FROM closing_plan_revisions
            WHERE plan_id = p.id AND (p.ends_before IS NULL OR effective_on &lt; p.ends_before)
            ORDER BY effective_on DESC LIMIT 1
        ) r ON true
        WHERE s.organization_id = #{organizationId}
        """;

    @Select("<script>" + PLAN_VIEW + GROUP_SCOPE + "ORDER BY p.starts_on DESC, p.id</script>")
    List<PlanRow> plans(@Param("organizationId") String organizationId, @Param("groupId") String groupId);

    @Select("<script>" + PLAN_VIEW + GROUP_SCOPE + "AND p.id = #{id}</script>")
    PlanRow plan(@Param("organizationId") String organizationId, @Param("id") String id, @Param("groupId") String groupId);

    @Select("""
        <script>
        SELECT r.plan_id, r.name, r.starts_at, r.ends_at
        FROM inspection_plan_rounds r
        JOIN closing_plans p ON p.id = r.plan_id
        JOIN stores s ON s.id = p.store_id
        WHERE s.organization_id = #{organizationId}
        """ + GROUP_SCOPE + """
        ORDER BY r.plan_id, r.round_number
        </script>
        """)
    List<RoundRow> rounds(@Param("organizationId") String organizationId, @Param("groupId") String groupId);

    @Select("""
        SELECT EXISTS (SELECT 1 FROM closing_plans
            WHERE store_id = #{input.storeId} AND shift_id = #{input.shiftId} AND template_id = #{input.templateId}
              AND inspection_type = #{input.inspectionType}
              AND (ends_before IS NULL OR (ends_before > starts_on AND ends_before > #{input.startsOn})))
        """)
    boolean hasOverlap(@Param("input") PlanInput input);

    @Insert("""
        INSERT INTO closing_plans (id, store_id, shift_id, title, template_version, starts_on, template_id,
                                   inspection_type, frequency, weekday_mask, month_day)
        VALUES (#{id}, #{input.storeId}, #{input.shiftId}, #{title}, #{input.templateVersion},
                #{input.startsOn}, #{input.templateId}, #{input.inspectionType}, #{input.frequency},
                #{weekdayMask}, #{input.monthDay,jdbcType=INTEGER})
        """)
    void createPlan(@Param("id") String id, @Param("input") PlanInput input, @Param("title") String title,
                    @Param("weekdayMask") int weekdayMask);

    @Insert("""
        INSERT INTO inspection_plan_rounds (plan_id, round_number, name, starts_at, ends_at)
        VALUES (#{planId}, #{roundNumber}, #{window.name}, #{window.startsAt}, #{window.endsAt})
        """)
    void createRound(@Param("planId") String planId, @Param("roundNumber") int roundNumber,
                     @Param("window") TimeWindow window);

    @Insert("""
        INSERT INTO closing_plan_items (plan_id, template_version, position, title, area, creates_issue,
                                        requires_photo_on_failure, input_type, unit, min_value, max_value,
                                        allow_not_applicable, severity, issue_sla_hours)
        SELECT #{planId}, version, position, title, area, creates_issue, requires_photo_on_failure,
               input_type, unit, min_value, max_value, allow_not_applicable, severity, issue_sla_hours
        FROM closing_template_items WHERE template_id = #{version.id} AND version = #{version.version}
        ON CONFLICT (plan_id, template_version, position) DO NOTHING
        """)
    void copyPlanItems(@Param("planId") String planId, @Param("version") TemplateHead version);

    @Insert("""
        INSERT INTO closing_plan_revisions (plan_id, effective_on, template_version, title)
        VALUES (#{planId}, #{effectiveOn}, #{version.version}, #{version.title})
        ON CONFLICT (plan_id, effective_on) DO UPDATE
            SET template_version = EXCLUDED.template_version, title = EXCLUDED.title
        """)
    void recordRevision(@Param("planId") String planId, @Param("effectiveOn") LocalDate effectiveOn,
                        @Param("version") TemplateHead version);

    @Update("UPDATE closing_plans SET ends_before = #{endsBefore} WHERE id = #{id}")
    void stopPlan(@Param("id") String id, @Param("endsBefore") LocalDate endsBefore);

    @Select("""
        SELECT store_id, business_date, kind FROM inspection_exemptions
        WHERE store_id = #{storeId} AND business_date >= #{today}
        ORDER BY business_date
        """)
    List<Exemption> exemptions(@Param("storeId") String storeId, @Param("today") LocalDate today);

    @Insert("""
        INSERT INTO inspection_exemptions (store_id, business_date, kind) VALUES (#{storeId}, #{businessDate}, #{kind})
        ON CONFLICT (store_id, business_date) DO UPDATE SET kind = EXCLUDED.kind
        """)
    void saveExemption(Exemption exemption);

    @Select("""
        SELECT EXISTS (SELECT 1 FROM closing_plans
            WHERE store_id = #{storeId} AND #{businessDate} BETWEEN starts_on AND generated_through)
        """)
    boolean hasProcessedDate(@Param("storeId") String storeId, @Param("businessDate") LocalDate businessDate);

    @Delete("DELETE FROM inspection_exemptions WHERE store_id = #{storeId} AND business_date = #{businessDate}")
    void removeExemption(@Param("storeId") String storeId, @Param("businessDate") LocalDate businessDate);

    record TemplateHead(String id, String title, int version) {}

    record PlanRow(String id, String storeId, String shiftId, String templateId, String title, int version,
                   LocalDate startsOn, LocalDate revisionStartsOn, LocalDate endsBefore, InspectionType inspectionType,
                   Frequency frequency, int weekdayMask, Integer monthDay, LocalDate generatedThrough) {}

    record RoundRow(String planId, String name, LocalTime startsAt, LocalTime endsAt) {
        TimeWindow window() {
            return new TimeWindow(name, startsAt, endsAt);
        }
    }
}
