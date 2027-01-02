import { ChevronDown, ListIcon } from "lucide-react";
import type { ReactNode } from "react";
import { SectionIndex, SectionIndexBody, SectionIndexLink } from "@/components/ui/section-index";

import { Button, buttonVariants } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";

import { SectionStack } from "./SectionStack";
import { StickyBar } from "./StickyBar";

export interface SettingsSection {
	/** Keep the fragment stable. Sign-in can return the reader to this section. */
	id: string;
	label: string;
	icon: ReactNode;
	content: ReactNode;
}

/**
 * The sections of a long settings page in reading order, with links that jump between them.
 *
 * **Use it** for a settings page with more sections than one screen shows. The page around it is
 * `<PageLayout width="sections">`, which centres the links and the sections as a pair.
 * **Not for** views that replace each other: use `Tabs`. For another arrangement of the links,
 * compose `SectionIndex`.
 *
 * The links stand beside the sections on a wide page and in one menu on a narrow one. The link of the
 * section in view is marked. Keep each section `id` stable: a link after sign-in returns to it.
 */
export function SettingsSections({
	sections,
	cards = false,
}: {
	sections: readonly SettingsSection[];
	/** Cards already separate adjacent regions. */
	cards?: boolean;
}) {
	return (
		<SectionIndex className="@container/settings">
			<div className="grid items-start gap-4 @4xl/settings:grid-cols-[14rem_minmax(0,1fr)] @4xl/settings:gap-10">
				<StickyBar
					render={<nav aria-label="Settings sections" />}
					className="@4xl/settings:top-4 @4xl/settings:max-h-[calc(100dvh-6rem)] @4xl/settings:overflow-y-auto @4xl/settings:p-1 @4xl/settings:after:hidden"
				>
					<DropdownMenu>
						<DropdownMenuTrigger
							render={<Button variant="outline" className="w-full @4xl/settings:hidden" />}
						>
							<ListIcon data-icon="inline-start" aria-hidden />
							Jump to a section
							<ChevronDown data-icon="inline-end" className="ms-auto" aria-hidden />
						</DropdownMenuTrigger>
						<DropdownMenuContent className="w-(--anchor-width)">
							{sections.map(({ id, icon, label }) => (
								<DropdownMenuItem key={id} render={<SectionIndexLink targetId={id} />}>
									{icon}
									<span className="in-aria-[current=location]:font-semibold">{label}</span>
								</DropdownMenuItem>
							))}
						</DropdownMenuContent>
					</DropdownMenu>
					<ul className="hidden flex-col gap-1 @4xl/settings:flex">
						{sections.map(({ id, icon, label }) => (
							<li key={id}>
								<SectionIndexLink
									targetId={id}
									className={buttonVariants({
										variant: "quiet",
										className:
											"w-full justify-start text-start aria-[current=location]:bg-highlight-wash aria-[current=location]:text-highlight",
									})}
								>
									{icon}
									{label}
								</SectionIndexLink>
							</li>
						))}
					</ul>
				</StickyBar>
				<SectionIndexBody
					className="min-w-0"
					render={cards ? <div className="space-y-5" /> : <SectionStack />}
				>
					{sections.map(({ id, content }) => (
						<div
							key={id}
							id={id}
							tabIndex={-1}
							className="min-w-0 scroll-mt-20 focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-ring [&_:focus]:scroll-mt-20 [&_[id]]:scroll-mt-20"
						>
							{content}
						</div>
					))}
				</SectionIndexBody>
			</div>
		</SectionIndex>
	);
}
