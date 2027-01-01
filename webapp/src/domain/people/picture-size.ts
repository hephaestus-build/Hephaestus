import { tools } from "@/domain/integrations/tools";

/** Asks the tool that serves the picture for one of this many pixels. Most hosts have no such option. */
export function avatarOfSize(url: string, pixels: number): string {
	const address = URL.parse(url);
	if (address === null) {
		return url;
	}
	for (const { pictureOfSize } of tools) {
		const sized = pictureOfSize?.(address, pixels);
		if (sized !== undefined) {
			return sized;
		}
	}
	return url;
}
