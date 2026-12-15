package xyz.erupt.annotation.constant;

/**
 * @author YuePeng
 * date 2019-07-05.
 */
public class AnnotationConst {

    public static final String ID = "id";

    public static final String LABEL = "name";

    public static final String REMARK = "remark";

    public static final String PID = "pid";

    public static final String EMPTY_STR = "";

    public static final int CODE_LENGTH = 64;

    public static final int REMARK_LENGTH = 2000;

    // Hibernate's Length.LONG32: the dialect's unbounded text column (text, longtext, clob, varchar(max)), never a LOB
    public static final int CONFIG_LENGTH = Integer.MAX_VALUE;
}
