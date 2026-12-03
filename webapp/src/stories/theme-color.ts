export function themeColor(
	element: Element,
	token: string,
	property: "background-color" | "border-top-color" | "color" = "background-color",
): string {
	const { ownerDocument } = element;
	const value = getComputedStyle(element).getPropertyValue(`--${token}`);
	if (!value) {
		throw new Error(`The story has no --${token} theme token.`);
	}
	const probe = ownerDocument.createElement("span");
	probe.hidden = true;
	probe.style.setProperty(property, value);
	ownerDocument.body.append(probe);
	const color = getComputedStyle(probe).getPropertyValue(property);
	probe.remove();
	return color;
}
