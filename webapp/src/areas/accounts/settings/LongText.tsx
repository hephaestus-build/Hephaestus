import type { ReactNode } from "react";

import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
	DialogTrigger,
} from "@/components/ui/dialog";

export interface LongTextProps {
	/** The link at the end of the muted line. */
	label: string;
	title: string;
	/** One sentence under the title. */
	description?: string;
	children: ReactNode;
}

/** What a setting says beyond its one muted line. A link at the end of that line opens it. */
export function LongText({ label, title, description, children }: LongTextProps) {
	return (
		<Dialog>
			<DialogTrigger
				render={<Button variant="link" size="inline" className="text-current underline" />}
			>
				{label}
			</DialogTrigger>
			<DialogContent className="sm:max-w-xl">
				<DialogHeader>
					<DialogTitle>{title}</DialogTitle>
					{description !== undefined && <DialogDescription>{description}</DialogDescription>}
				</DialogHeader>
				<DialogBody className="space-y-4">{children}</DialogBody>
			</DialogContent>
		</Dialog>
	);
}
