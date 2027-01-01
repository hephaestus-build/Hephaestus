/** Asks GitHub for a picture of this many pixels instead of the full one. Other hosts have no such option. */
export function avatarOfSize(url: string, pixels: number): string {
	const address = URL.parse(url);
	if (address?.hostname !== "avatars.githubusercontent.com") {
		return url;
	}
	address.searchParams.set("s", String(pixels));
	return address.href;
}
