import { useSearch } from "@tanstack/react-router";
import { screen, type userEvent as storyUserEvent, within } from "storybook/test";
import { ItemReference } from "@/integrations/items/ItemReference";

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
	return (
		<DetailStackLink entry={personLevel(ada.login)}>
			<ItemReference to={ada.reference} level="named" interactive={false} />
		</DetailStackLink>
	);
}

export async function expectActivityDrawerReflow(userEvent: Pick<typeof storyUserEvent, "click">) {
	const person = await screen.findByRole("dialog", { name: /Ada Lovelace/u });
	await expectSettledVisible(person);
	await expectDialogFitsViewport(person);
	await expectNoPageOverflow();
	await expectNoPanelOverflow(person);
	await expectTablesScrollInPlace(person, { expectOverflow: true });
	const member = within(person);
	const close = member.getByRole("button", { name: "Close" });
	await expectControlOnScreen(close);
	await expectReachableControls(member.queryAllByRole("button", { name: /^(?!Close$)\S/u }));
	await expectReachableControls(
		member.getAllByRole("link", { name: /^(?:Code changes|Reviews|Issues|Comments)\b/u }),
	);
	await expectReachableInlineLinks(member.getAllByRole("link", { name: /opens in a new tab/u }));
	await userEvent.click(member.getByRole("link", { name: /^Reviews/u }));

	const category = await screen.findByRole("dialog", { name: "Reviews" });
	await expectSettledVisible(category);
	await expectNoPageOverflow();
	await expectNoPanelOverflow(category);
	await expectDialogFitsViewport(category);
	const nested = within(category);
	const crumb = nested.getByRole("button", { name: /Ada Lovelace/u });
	await expectWithinViewport(crumb);
	await expectTouchTarget(crumb);
	const back = nested.getByRole("button", { name: "Back" });
	await expectControlOnScreen(back);
	await expectReachableControls(
		nested.queryAllByRole("button", { name: /^(?!Back$|Ada Lovelace)\S/u }),
	);
	await expectReachableInlineLinks(nested.queryAllByRole("link", { name: /opens in a new tab/u }));
	await userEvent.click(back);
	await expectSettledVisible(close);
	await expectControlOnScreen(close);
}
