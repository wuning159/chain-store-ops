package cn.chainstore.ops.closing;

import cn.chainstore.ops.closing.IssueArchiveApi.Entry;
import cn.chainstore.ops.closing.IssueArchiveApi.Search;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface IssueArchiveMapper {
    // 用原营业日与发现快照检索，转派、接手和关单都不会改变档案归属。
    @Select("""
        <script>
        SELECT u.id, u.code, u.title, u.area, s.id AS store_id, s.name AS store_name, s.zone_id AS store_zone_id,
               u.business_date, u.found_at, u.status, u.source, u.severity
        FROM issues_with_origin u JOIN stores s ON s.id = u.store_id
        WHERE s.organization_id = #{organizationId}
        <if test="storeId != null">AND u.store_id = #{storeId}</if>
        <if test="search.from != null">AND u.business_date &gt;= #{search.from}</if>
        <if test="search.through != null">AND u.business_date &lt;= #{search.through}</if>
        <if test="search.status != null">AND u.status = #{search.status}</if>
        <if test="search.source != null">AND u.source = #{search.source}</if>
        <if test="search.severity != null">AND u.severity = #{search.severity}</if>
        <if test="search.q != null and search.q != ''">
            AND (strpos(lower(u.code), lower(#{search.q})) > 0 OR strpos(lower(u.title), lower(#{search.q})) > 0
                 OR strpos(lower(u.area), lower(#{search.q})) > 0)
        </if>
        ORDER BY u.business_date DESC, u.found_at DESC, u.id DESC
        </script>
        """)
    IPage<Entry> archive(Page<Entry> page, @Param("organizationId") String organizationId,
                         @Param("storeId") String storeId, @Param("search") Search search);

    @Select("""
        <script>
        SELECT count(*) FROM issues u JOIN stores s ON s.id = u.store_id
        WHERE s.organization_id = #{organizationId}
        <if test="storeId != null">AND u.store_id = #{storeId}</if>
          AND u.id IN <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    long countVisibleIssues(@Param("organizationId") String organizationId, @Param("storeId") String storeId,
                            @Param("ids") List<String> ids);
}
