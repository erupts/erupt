package xyz.erupt.core.constant;

/**
 * @author YuePeng
 * date 10/15/18.
 */
public class EruptRestPath {

    public static final String ERUPT_API = "/erupt-api";

    // UI build
    public static final String ERUPT_BUILD = ERUPT_API + "/build";

    // Data
    public static final String ERUPT_DATA = ERUPT_API + "/data";

    // Data CRUD operations
    public static final String ERUPT_DATA_MODIFY = ERUPT_DATA + "/modify";

    // Path variable that names the erupt a route serves; what an ERUPT route is authorized against
    public static final String ERUPT_VAR = "erupt";

    // Path segment substituted with the erupt name in remote proxy path templates
    public static final String ERUPT_NAME_HOLDER = "/{" + ERUPT_VAR + "}";

    // Components
    public static final String ERUPT_COMP = ERUPT_API + "/comp";

    // Excel
    public static final String ERUPT_EXCEL = ERUPT_API + "/excel";

    // File
    public static final String ERUPT_FILE = ERUPT_API + "/file";


    // Tools
    public static final String ERUPT_TOOL = ERUPT_API + "/tool";

    // Attachment virtual path
    public static final String ERUPT_ATTACHMENT = "/erupt-attachment";

    // Menu type value permission
    public static final String ERUPT_CODE_PERMISSION = ERUPT_API + "/erupt-permission";

}
