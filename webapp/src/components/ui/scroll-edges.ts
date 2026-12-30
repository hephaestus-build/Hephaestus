/**
 * The soft edges of a scroll region under a header or above a footer. An edge fades only while more
 * content is behind it. A browser without scroll-driven animations keeps the plain edge. The fade
 * makes room for the focus ring of the region, and a focused control inside stops clear of it.
 */
export const SCROLL_EDGES =
	"scroll-py-6 [--scroll-fade-reveal:1.25rem] [--scroll-fade-size:1.25rem] supports-[animation-timeline:scroll()]:scroll-fade-y focus-visible:mask-none forced-colors:mask-none";
