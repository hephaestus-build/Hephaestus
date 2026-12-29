/** Get started on the setup page: the fragment that leads there, and the value of its menu item. */
export const GET_STARTED_ID = "get-started";

/** The heading that Get started leads to. While it loads, the page around it, from which it takes the focus. */
export function getStartedHeading() {
	return (
		document.getElementById(`${GET_STARTED_ID}-title`) ?? document.getElementById("main-content")
	);
}
