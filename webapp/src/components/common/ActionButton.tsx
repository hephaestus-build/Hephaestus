import type { ComponentProps } from "react";

import { Button } from "@/components/ui/button";

export function ActionButton(props: Omit<ComponentProps<typeof Button>, "variant">) {
	return <Button variant="action" {...props} />;
}
