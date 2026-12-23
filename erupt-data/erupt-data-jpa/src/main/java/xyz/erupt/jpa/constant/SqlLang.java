package xyz.erupt.jpa.constant;

/**
 * @author YuePeng
 * date 2024/3/31 22:28
 */
public class SqlLang {

    public static final String SELECT = "select ";

    public static final String DISTINCT = "distinct ";

    public static final String DOT = ".";

    public static final String COMMA = ",";

    public static final String AS = " as ";

    public static final String FROM = " from ";

    public static final String WHERE = " where ";

    public static final String AND = " and ";

    public static final String OR = " or ";

    public static final String ORDER_BY = " order by ";

    public static final String EQ = " = ";
    public static final String NE = " != ";
    public static final String GT = " > ";
    public static final String GE = " >= ";
    public static final String LT = " < ";
    public static final String LE = " <= ";
    public static final String IS_NULL = " is null";
    public static final String IS_NOT_NULL = " is not null";
    public static final String LIKE = " like ";
    public static final String NOT_LIKE = " not like ";
    public static final String BETWEEN = " between ";
    public static final String NOT_BETWEEN = " not between ";
    public static final String IN = " in ";
    public static final String NOT_IN = " not in ";
    public static final String COUNT = "count";
    public static final String SUM = "sum";
    public static final String AVG = "avg";
    public static final String MAX = "max";
    public static final String MIN = "min";
    public static final String LEFT_JOIN = " left outer join ";
    // hql's constructor of a row as a map keyed by the column aliases
    public static final String NEW_MAP = "new map";
    public static final String ALWAYS_TRUE = "1 = 1";
    public static final String UPDATE = "update ";
    public static final String SET = " set ";
    public static final String ALL = "*";
    // a constant to select when only the presence of a row matters
    public static final String ONE = "1";
    public static final String COUNT_ALL = "count(*)";
    public static final String ALWAYS_FALSE = "1 = 0";
    // a positional jdbc parameter, and the prefix of a named one
    public static final String PARAM = "?";
    public static final String NAMED_PARAM = ":";
    public static final String SPACE = " ";
    public static final String LEFT_BRACKET = "(";
    public static final String RIGHT_BRACKET = ")";

    // a function call: name(argument)
    public static String call(String function, String argument) {
        return function + LEFT_BRACKET + argument + RIGHT_BRACKET;
    }

}
