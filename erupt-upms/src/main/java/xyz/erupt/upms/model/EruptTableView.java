package xyz.erupt.upms.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.TenantId;
import org.hibernate.type.SqlTypes;
import xyz.erupt.annotation.constant.AnnotationConst;
import xyz.erupt.upms.helper.HyperModelCreatorOnlyVo;
import xyz.erupt.upms.helper.UpmsTenant;

import java.util.Date;

/**
 * A view a user saved over the table of one model: its sort, search, columns and the
 * {@code @Vis} it opens on, as one JSON document the frontend owns. A private view is its creator's
 * alone; a shared one is listed to everyone who can open the model, and stays its creator's (or a
 * super admin's) to change.
 * <p>
 * {@code tenantId} is the owner, handled as in the user directory ({@link EruptUser}): Hibernate
 * restricts every query to the session's tenant and stamps it on insert, so one tenant never lists
 * another's views.
 *
 * @author YuePeng
 * date 2026/12/04
 */
@Entity
@Table(name = "e_upms_table_view", indexes = @Index(name = "idx_upms_table_view_erupt", columnList = "erupt"))
@Getter
@Setter
public class EruptTableView extends HyperModelCreatorOnlyVo {

    // Owner tenant, UpmsTenant.PLATFORM for the platform, restricted and stamped by Hibernate
    // (see UpmsTenantIdentifierResolver)
    @TenantId
    @ColumnDefault("'" + UpmsTenant.PLATFORM + "'")
    @Column(length = AnnotationConst.CODE_LENGTH, nullable = false)
    private String tenantId;

    // the model name, "nodeName.eruptName" for a model of an erupt-cloud node
    @Column(length = 100, nullable = false)
    private String erupt;

    @Column(length = 64, nullable = false)
    private String name;

    // listed to every user of the model, not only to its creator
    @Column(nullable = false)
    private Boolean shared;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(length = AnnotationConst.CONFIG_LENGTH)
    private String config;

    private Date updateTime;

}
