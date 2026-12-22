package xyz.erupt.annotation.fun;

import lombok.Getter;
import lombok.Setter;
import xyz.erupt.annotation.sub_erupt.Power;

/**
 * @author YuePeng
 * date 2020-08-07
 */
@Getter
@Setter
public class PowerObject {

    private boolean add = true;

    private boolean edit = true;

    private boolean delete = true;

    private boolean query = true;

    private boolean viewDetails = true;

    private boolean export = true;

    private boolean importable = true;

    private boolean print = true;

    private boolean copy = true;

    private boolean cellEdit = true;

    private boolean batchEdit = true;

    private boolean sheetEdit = true;

    private boolean ai = true;

    private boolean comment = true;

    private boolean revision = true;

    public PowerObject(Power power) {
        this.add = power.add();
        this.delete = power.delete();
        this.edit = power.edit();
        this.query = power.query();
        this.viewDetails = power.viewDetails();
        this.export = power.export();
        this.importable = power.importable();
        this.print = power.print();
        this.copy = power.copy();
        this.cellEdit = power.cellEdit();
        this.batchEdit = power.batchEdit();
        this.sheetEdit = power.sheetEdit();
        this.ai = power.ai();
        this.comment = power.comment();
        this.revision = power.revision();
    }

    public PowerObject() {
    }

}
