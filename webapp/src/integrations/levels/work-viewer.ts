/**
 * Who reads a work page. Access decides what is on the page, never which page it is: a visitor gets
 * the same page, table and level as a member, without what is about the reader and without what
 * they may not open. A component removes sections, columns and rows for a viewer and renders no
 * second layout; a section with nothing for the viewer is absent.
 */
export type WorkViewer = "visitor" | "member" | "admin";
