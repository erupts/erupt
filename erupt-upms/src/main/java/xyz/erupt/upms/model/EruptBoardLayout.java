package xyz.erupt.upms.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.TenantId;
import org.hibernate.type.SqlTypes;
import xyz.erupt.annotation.constant.AnnotationConst;
import xyz.erupt.jpa.model.BaseModel;
import xyz.erupt.upms.helper.UpmsTenant;

import java.util.Date;

/**
 * A board of widgets as it is arranged for all of its users, each in their tenant: a list of
 * {@link xyz.erupt.upms.vo.WidgetTile} as one JSON document.
 * <p>
 * {@code tenantId} is handled as in {@link EruptTableView}.
 *
 * @author YuePeng
 * date 2026/12/30
 */
@Entity
// one row a board: two saves arriving together must not leave two
@Table(name = "e_upms_board_layout", uniqueConstraints = @UniqueConstraint(name = "uk_upms_board_layout", columnNames = {"tenant_id", "board"}))
@Getter
@Setter
public class EruptBoardLayout extends BaseModel {

    @TenantId
    @ColumnDefault("'" + UpmsTenant.PLATFORM + "'")
    @Column(length = AnnotationConst.CODE_LENGTH, nullable = false)
    private String tenantId;

    // EruptBoard.code, or EruptBoard.HOME
    @Column(length = AnnotationConst.CODE_LENGTH, nullable = false)
    private String board;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(length = AnnotationConst.CONFIG_LENGTH)
    private String config;

    // seconds between reloads of the page, 0 for none
    private Integer refresh;

    private Date updateTime;

}
