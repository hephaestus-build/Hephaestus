import { cva } from "class-variance-authority";

/** The section title classes, for a heading that names a group without being a region of its own. */
export const sectionTitleVariants = cva("text-foreground", {
	variants: {
		size: {
			/** A subsection inside a panel or a page region. */
			sm: "text-sm font-medium",
			/** A quiet label over a group of related facts. */
			label: "text-sm font-semibold text-muted-foreground",
			/** A section of an admin page, one step below the page title. */
			md: "text-lg font-semibold tracking-tight",
			/** A major section on a long page. */
			lg: "text-xl type-display",
		},
	},
	defaultVariants: { size: "md" },
});
