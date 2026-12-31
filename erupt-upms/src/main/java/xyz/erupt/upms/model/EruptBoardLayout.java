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
 * A board of widgets as somebody arranged it: a list of {@link xyz.erupt.upms.vo.WidgetTile} as one JSON
 * document. Each user may keep one of their own per board; the one of {@link #EVERYONE} is
 * what the board's users start from, each in their tenant.
 * <p>
 * {@code tenantId} is handled as in {@link EruptTableView}.
 *
 * @author YuePeng
 * date 2026/12/30
 */
@Entity
// one row a board and user: two saves arriving together must not leave two. The user is a plain number so that
// the layout of everyone is a value like any other: a null would not be told from another null
@Table(name = "e_upms_board_layout", uniqueConstraints = @UniqueConstraint(name = "uk_upms_board_layout", columnNames = {"tenant_id", "board", "user_id"}))
@Getter
@Setter
public class EruptBoardLayout extends BaseModel {

    // in place of a user: the layout a board's users start from
    public static final long EVERYONE = 0;

    @TenantId
    @ColumnDefault("'" + UpmsTenant.PLATFORM + "'")
    @Column(length = AnnotationConst.CODE_LENGTH, nullable = false)
    private String tenantId;

    // EruptBoard.code, or EruptBoard.HOME
    @Column(length = AnnotationConst.CODE_LENGTH, nullable = false)
    private String board;

    @Column(nullable = false)
    private Long userId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(length = AnnotationConst.CONFIG_LENGTH)
    private String config;

    // seconds between reloads of the page, 0 for none
    private Integer refresh;

    private Date updateTime;

}
