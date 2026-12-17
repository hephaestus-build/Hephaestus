import { cleanup, render, screen, waitFor } from "@testing-library/react";
import { beforeAll } from "vitest";

import { Drawer, DrawerContent, DrawerTitle } from "@/components/ui/drawer";

// The first drawer of a page loads the drawer's sheet code with a dynamic import, and keeps its
// content hidden until the code arrives (`patches/NOTICE.md` § @ui-sdk/core). A test reads the
// drawer as soon as it renders, so each test file starts with the code loaded, as a page does after
// its first drawer. The story `DetailDrawerStack / Every level is in front` covers the wait itself.
// The package exports neither the sheet module nor a promise for it, so the setup opens one drawer
// through the app's own component and waits until its content shows.
beforeAll(async () => {
	render(
		<Drawer open>
			<DrawerContent>
				<DrawerTitle>Sheet code</DrawerTitle>
			</DrawerContent>
		</Drawer>,
	);
	await waitFor(() => screen.getByRole("dialog", { name: "Sheet code" }), { timeout: 10_000 });
	cleanup();
});
