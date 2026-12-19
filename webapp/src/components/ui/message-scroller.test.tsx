import { fireEvent, render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";

import {
	MessageScroller,
	MessageScrollerContent,
	MessageScrollerItem,
	MessageScrollerProvider,
	MessageScrollerViewport,
} from "./message-scroller";

// The list finds the viewport by the `data-slot` that UI SDK's scroll area documents. jsdom lays out
// nothing, so the view is at the start, and asking for it shows that the list hears the viewport.
it("hears the scroll of UI SDK's scroll area viewport", () => {
	const onStart = vi.fn();
	render(
		<MessageScrollerProvider onStart={onStart}>
			<MessageScroller>
				<MessageScrollerViewport aria-label="Messages">
					<MessageScrollerContent>
						<MessageScrollerItem messageId="a">A message</MessageScrollerItem>
					</MessageScrollerContent>
				</MessageScrollerViewport>
			</MessageScroller>
		</MessageScrollerProvider>,
	);
	fireEvent.scroll(screen.getByRole("region", { name: "Messages" }));
	expect(onStart).toHaveBeenCalledOnce();
});
