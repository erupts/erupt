package xyz.erupt.annotation.sub_erupt;

public @interface Layout {

    //Form size
    FormSize formSize() default FormSize.DEFAULT;

    //Render the form as a step-by-step wizard: each DIVIDE field starts a new step,
    //with its title/desc as the step title/description
    boolean formSteps() default false;

    //Number of fixed columns on the left side of the table
    int tableLeftFixed() default 0;

    //Number of fixed columns on the right side of the table
    int tableRightFixed() default 0;

    //Paging mode
    PagingType pagingType() default PagingType.BACKEND;

    //Page size
    int pageSize() default 10;

    //Available page size options
    int[] pageSizes() default {10, 20, 30, 50, 100, 300, 500};

    //Data refresh interval in milliseconds
    int refreshTime() default -1;

    String tableWidth() default "";

    String tableOperatorWidth() default "";

    //Cut a cell that overflows its column width off with an ellipsis; false lets it wrap onto
    //further lines instead, which also keeps every action of a crowded operation column reachable
    boolean tableTruncate() default true;

    //Collapse delete/edit/view buttons into a dropdown menu in the toolbar
    boolean collapseActionButton() default false;

    //Query the table as soon as a pick-type search condition (choice, boolean, date, reference) changes;
    //typed conditions (text, number) still wait for Enter or the query button.
    //eruptSiteConfig.autoQuery = false turns it off for the whole site
    boolean autoQuery() default true;

    enum FormSize {
        //Default
        DEFAULT,
        //Full line
        FULL_LINE
    }

    enum PagingType {
        //Backend paging
        BACKEND,
        //Frontend paging
        FRONT,
        //No paging: one request for pageSizes[pageSizes.length - 1] * 10 records, rows beyond that are not shown
        NONE
    }

}
