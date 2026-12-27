import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { GuideHeader } from "@/stories/GuideHeader";
import { expectNoPageOverflow } from "@/stories/reflow";
import { productAreas } from "@/stories/story-groups";

import { ArrowRightIcon, ContactRoundIcon, Settings2Icon, UsersIcon } from "lucide-react";
import { Tabs, TabsList, TabsTrigger, TabsContent } from "@/components/ui/tabs";
import { recipes, workflows } from "@/stories/recipes";

const icons = {
	"Workspace member": ContactRoundIcon,
	"Workspace admin": UsersIcon,
	"Instance admin": Settings2Icon,
};

function Guide() {
	return (
		<main className="mx-auto max-w-5xl space-y-6 px-4 py-6 text-sm sm:px-8 sm:py-10">
			<GuideHeader page="workflows" />
			<Tabs defaultValue="tasks">
				<TabsList aria-label="Browse workflows" variant="line">
					<TabsTrigger value="tasks">Tasks</TabsTrigger>
					<TabsTrigger value="reuse">Reuse</TabsTrigger>
					<TabsTrigger value="areas">Areas</TabsTrigger>
				</TabsList>
				<TabsContent value="tasks">
					<p className="mb-6 leading-relaxed text-muted-foreground">
						Open each step in Canvas to try the controls and inspect the result.
					</p>
					<div className="space-y-8">
						{workflows.map(({ role, tasks }) => {
							const Icon = icons[role];
							return (
								<section key={role} aria-label={role}>
									<h2 className="mb-2 flex items-center gap-2 text-lg type-display">
										<Icon aria-hidden className="size-4 text-muted-foreground" />
										{role}
									</h2>
									<div className="divide-y border-y">
										{tasks.map(([task, steps]) => (
											<div
												key={task}
												className="grid items-baseline gap-2 py-4 md:grid-cols-[14rem_minmax(0,1fr)] md:gap-6"
											>
												<h3 className="font-medium">{task}</h3>
												<ol className="flex flex-col gap-2 sm:flex-row sm:flex-wrap">
													{steps.map(([name, id], index) => (
														<li key={id} className="flex items-center gap-2">
															{index > 0 && (
																<ArrowRightIcon
																	aria-hidden
																	className="hidden size-3.5 text-muted-foreground sm:block"
																/>
															)}
															<span
																aria-hidden
																className="text-muted-foreground tabular-nums sm:hidden"
															>
																{index + 1}.
															</span>
															<InlineLink
																target="_top"
																tone="prose"
																href={`./?path=/story/product-${id}`}
															>
																{name}
															</InlineLink>
														</li>
													))}
												</ol>
											</div>
										))}
									</div>
								</section>
							);
						})}
					</div>
				</TabsContent>
				<TabsContent value="reuse">
					<p className="mb-4 leading-relaxed text-muted-foreground">
						Compare a primitive, a shared pattern and a working example in the product.
					</p>
					<div className="divide-y border-y">
						{recipes.map(({ task, links, reason }) => (
							<section
								key={task}
								className="grid items-baseline gap-1 py-4 sm:grid-cols-[12rem_minmax(0,1fr)] sm:gap-6"
							>
								<h2 className="font-semibold">{task}</h2>
								<div className="space-y-1.5">
									<ul className="flex flex-wrap items-center gap-x-2 gap-y-1">
										{links.map(({ label, href }, index) => (
											<li className="flex items-center gap-2" key={href}>
												{index > 0 && (
													<ArrowRightIcon aria-hidden className="size-3.5 text-muted-foreground" />
												)}
												<InlineLink tone="prose" target="_top" href={href}>
													{label}
												</InlineLink>
											</li>
										))}
									</ul>
									<p className="leading-relaxed text-pretty text-muted-foreground">{reason}</p>
								</div>
							</section>
						))}
					</div>
				</TabsContent>
				<TabsContent value="areas">
					<p className="mb-4 leading-relaxed text-muted-foreground">
						Product groups pages and their parts by area. Filter by the page or drawer-level tag to
						compare them across areas.
					</p>
					<dl className="divide-y border-y">
						{productAreas.map(({ id, name, task, example, link }) => (
							<div
								key={id}
								className="grid items-baseline gap-1 py-3 sm:grid-cols-[9rem_minmax(0,1fr)] sm:gap-5"
							>
								<dt className="font-semibold">{name}</dt>
								<dd className="grid items-baseline gap-1 sm:grid-cols-[minmax(0,1fr)_11rem] sm:gap-5">
									<span className="text-pretty text-muted-foreground">{task}</span>
									<span>
										<InlineLink
											tone="prose"
											target="_top"
											href={`./?path=/docs/product-${id}-${example.toLowerCase()}--docs`}
										>
											{link}
										</InlineLink>
									</span>
								</dd>
							</div>
						))}
					</dl>
				</TabsContent>
			</Tabs>
		</main>
	);
}

const meta = preview.meta({
	component: Guide,
	parameters: {
		layout: "fullscreen",
		chromatic: { disableSnapshot: true },
	},
});

export const Workflows = meta.story();
export const Narrow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		await userEvent.click(canvas.getByRole("tab", { name: "Tasks" }));
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("link", { name: "Settings sections" })).toHaveAttribute(
			"href",
			"./?path=/docs/patterns-page-structure-settingssections--docs",
		);
		await expectNoPageOverflow();
		await userEvent.keyboard("{ArrowRight}");
		await expectNoPageOverflow();
		await expect(canvas.getByRole("link", { name: "Practice profile" })).toHaveAttribute(
			"href",
			"./?path=/docs/product-mentor-feedback-practiceprofilepage--docs",
		);
	},
});
