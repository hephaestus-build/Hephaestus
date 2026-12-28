import { cn } from "cn";
import { PanelLeftIcon } from "lucide-react";
import { type Ref, useSyncExternalStore } from "react";

import { SidebarTrigger } from "@/components/ui/sidebar";

export interface PhoneNavigationButtonProps {
	/** What waits behind the closed navigation, such as "new answer". It shows as a dot. */
	waiting?: string;
	ref?: Ref<HTMLButtonElement>;
}

/**
 * The one control of the shell on a phone. It stands on the first line of the page, beside a title that
 * makes room for it (`PageHeader`). A page that starts with something else gets a line of its own above
 * it, so the button never covers a title or an action. It stays in reach after scrolling, and has an
 * edge only then, when it floats over the page.
 */
export function PhoneNavigationButton({ waiting, ref }: PhoneNavigationButtonProps) {
	const floating = useSyncExternalStore(subscribeToScroll, isScrolled);
	return (
		<div
			data-slot="phone-navigation"
			className={cn(
				"peer/phone-navigation h-[calc(env(safe-area-inset-top)+3.25rem)] shrink-0",
				"[&:has(+main_[data-title-line]):not(:has(+main_[data-slot=page-notice]))]:h-[env(safe-area-inset-top)]",
			)}
		>
			<div
				className={cn(
					"fixed start-[calc(env(safe-area-inset-left)+0.5rem)] top-[calc(env(safe-area-inset-top)+0.5rem)] z-30 rounded-lg transition-[background-color,box-shadow] duration-150 motion-reduce:transition-none",
					floating && "bg-background/90 shadow-sm ring-1 ring-foreground/10 backdrop-blur-sm",
				)}
			>
				<SidebarTrigger ref={ref} className="size-11">
					<PanelLeftIcon aria-hidden className="size-5 rtl:-scale-x-100" />
					{waiting !== undefined && <span className="sr-only">{waiting}, </span>}
				</SidebarTrigger>
				{waiting !== undefined && (
					<span
						aria-hidden
						className="pointer-events-none absolute end-2 top-2 size-2 rounded-full bg-primary ring-2 ring-background"
					/>
				)}
			</div>
		</div>
	);
}

function subscribeToScroll(onChange: () => void) {
	window.addEventListener("scroll", onChange, { passive: true });
	return () => window.removeEventListener("scroll", onChange);
}

function isScrolled() {
	return window.scrollY > 8;
}
