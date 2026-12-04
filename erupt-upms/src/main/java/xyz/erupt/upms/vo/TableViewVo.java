package xyz.erupt.upms.vo;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import lombok.Getter;
import lombok.Setter;
import xyz.erupt.upms.model.EruptTableView;

/**
 * A saved table view as the table page lists it.
 */
@Getter
@Setter
public class TableViewVo {

    private Long id;

    private String name;

    // listed to every user of the model
    private boolean shared;

    // what the table holds while the view is on (sort, search, columns, layout), as the frontend saved it
    private JsonElement config;

    // the creator's name, shown beside a shared view of someone else
    private String owner;

    // the current user created it
    private boolean mine;

    // the current user may save over, rename or delete it: its creator or a super admin
    private boolean editable;

    public static TableViewVo of(EruptTableView view, Long uid, boolean superAdmin) {
        TableViewVo vo = new TableViewVo();
        vo.setId(view.getId());
        vo.setName(view.getName());
        vo.setShared(Boolean.TRUE.equals(view.getShared()));
        vo.setConfig(null == view.getConfig() ? null : JsonParser.parseString(view.getConfig()));
        vo.setOwner(null == view.getCreateUser() ? null : view.getCreateUser().getName());
        vo.setMine(null != uid && null != view.getCreateUser() && uid.equals(view.getCreateUser().getId()));
        vo.setEditable(vo.isMine() || superAdmin);
        return vo;
    }

}
