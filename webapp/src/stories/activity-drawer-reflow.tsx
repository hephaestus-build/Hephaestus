import { useSearch } from "@tanstack/react-router";
import { expect, screen, type userEvent as storyUserEvent, within } from "storybook/test";

import { personLevel } from "@/areas/work/activity/activity-search";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { ada } from "@/stories/activity-story-data";
import { expectSettledVisible } from "@/stories/overlay";
import {
	expectControlOnScreen,
	expectDialogFitsViewport,
	expectNoPageOverflow,
	expectNoPanelOverflow,
	expectReachableControls,
	expectReachableInlineLinks,
	expectTablesScrollInPlace,
	expectWithinViewport,
} from "@/stories/reflow";
import { expectTouchTarget } from "@/test/controls";

export function useActivityDrawerStory() {
	const detail = useSearch({ strict: false, select: (search) => stackInSearch(search.detail) });
	const { close } = useDetailStack();
	return { detail, close };
}

export function ActivityPersonLink() {
	return <DetailStackLink entry={personLevel(ada.login)}>Ada Lovelace</DetailStackLink>;
}

export async function expectActivityDrawerReflow(userEvent: Pick<typeof storyUserEvent, "click">) {
	const person = await screen.findByRole("dialog", { name: "Ada Lovelace" });
	await expectSettledVisible(person);
	await expectDialogFitsViewport(person);
	await expectNoPageOverflow();
	await expectNoPanelOverflow(person);
	await expectTablesScrollInPlace(person);
	const member = within(person);
	const repositories = member.getByRole("table", { name: "Repositories" });
	await expect(repositories.scrollWidth).toBeLessThanOrEqual(repositories.clientWidth + 1);
	const close = member.getByRole("button", { name: "Close" });
	await expectControlOnScreen(close);
	await expectReachableControls(member.queryAllByRole("button", { name: /^(?!Close$)\S/u }));
	await expectReachableControls(
		member.getAllByRole("link", { name: /^(?:Pull requests|Reviews|Issues|Comments)\b/u }),
	);
	await expectReachableInlineLinks(member.getAllByRole("link", { name: /opens in a new tab/u }));
	await userEvent.click(member.getByRole("link", { name: /^Reviews/u }));

	const category = await screen.findByRole("dialog", { name: "Reviews" });
	await expectSettledVisible(category);
	await expectNoPageOverflow();
	await expectNoPanelOverflow(category);
	await expectDialogFitsViewport(category);
	const nested = within(category);
	const crumb = nested.getByRole("button", { name: "Ada Lovelace" });
	await expectWithinViewport(crumb);
	await expectTouchTarget(crumb);
	const back = nested.getByRole("button", { name: "Back" });
	await expectControlOnScreen(back);
	await expectReachableControls(
		nested.queryAllByRole("button", { name: /^(?!Back$|Ada Lovelace$)\S/u }),
	);
	await expectReachableInlineLinks(nested.queryAllByRole("link", { name: /opens in a new tab/u }));
	await userEvent.click(back);
	await expectSettledVisible(close);
	await expectControlOnScreen(close);
}
