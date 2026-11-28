import { navigate } from "astro:transitions/client";
import { Banner } from "fumadocs-ui/components/banner";
import { RootProvider } from "fumadocs-ui/provider/astro";
import { lazy, type ReactNode } from "react";

import { useThemeCookie } from "@/components/theme-cookie";
import { BASE, SITE_URL } from "@/lib/site";
import { candidateNotice, channel } from "@/lib/version";

const base = BASE;
// The dialog and its Pagefind client load when a reader opens search.
const SearchDialog = lazy(async () => import("@/components/search"));

export interface ProviderProps {
	/** `Astro.url.pathname` */
	pathname: string;
	/** `Astro.params` */
	params: Record<string, string | undefined>;
	children?: ReactNode;
}

// The banner text wraps on a phone, so its height follows the text, and the side padding keeps it clear of the close button.
const BANNER = "min-h-12 px-10 py-2";

function Announcement() {
	if (channel === "next") {
		return (
			<Banner changeLayout={false} height="auto" className={BANNER}>
				<span>
					<strong>Unreleased:</strong> these docs describe the next release.{" "}
					<a className="underline" href={`${SITE_URL}/`}>
						Read the docs of the latest release
					</a>
					.
				</span>
			</Banner>
		);
	}
	return candidateNotice ? (
		<Banner id="pre-1-0" changeLayout={false} height="auto" className={BANNER}>
			<span>
				Hephaestus 1.0 is in <strong>release candidates</strong>: only the latest release is
				supported.{" "}
				<a className="underline" href={`${base}admin/compatibility-policy`}>
					Read the compatibility policy
				</a>
				.
			</span>
		</Banner>
	) : null;
}

function ThemeCookie(): ReactNode {
	useThemeCookie();
	return null;
}

export function Provider({ pathname, params, children }: ProviderProps) {
	// With `build.format: "file"`, the build renders `user/overview` at `/user/overview.html`. The page tree and the
	// served URL have no extension, and the sidebar finds the current guide and page only by that URL.
	const url = pathname.replace(/\.html$/u, "");
	return (
		<RootProvider pathname={url} params={params} navigate={navigate} search={{ SearchDialog }}>
			<ThemeCookie />
			<Announcement />
			{children}
		</RootProvider>
	);
}
