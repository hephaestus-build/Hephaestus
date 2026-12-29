import { ChevronDownIcon, HistoryIcon, ListChecksIcon, FolderGit2Icon } from "lucide-react";
import type { ReactElement } from "react";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuTrigger,
	DropdownMenuContent,
	DropdownMenuItem,
} from "@/components/ui/dropdown-menu";
import { Item, ItemContent, ItemTitle, ItemDescription, ItemMedia } from "@/components/ui/item";

interface StartReviewMenuProps {
	onWork?: () => void;
	pastWork: ReactElement;
	onScan?: () => void;
}

export function StartReviewMenu({ onWork, pastWork, onScan }: StartReviewMenuProps) {
	return (
		<DropdownMenu>
			<DropdownMenuTrigger render={<Button />}>
				Start a review
				<ChevronDownIcon aria-hidden data-icon="inline-end" />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end" className="w-80">
				{onWork && (
					<DropdownMenuItem onSelect={onWork}>
						<Item size="xs">
							<ItemMedia variant="icon">
								<ListChecksIcon aria-hidden />
							</ItemMedia>
							<ItemContent>
								<ItemTitle>Choose a work item</ItemTitle>
								<ItemDescription>Review one item from a connected provider.</ItemDescription>
							</ItemContent>
						</Item>
					</DropdownMenuItem>
				)}
				<DropdownMenuItem render={pastWork}>
					<Item size="xs">
						<ItemMedia variant="icon">
							<HistoryIcon aria-hidden />
						</ItemMedia>
						<ItemContent>
							<ItemTitle>Review past work</ItemTitle>
							<ItemDescription>Choose earlier work in review settings.</ItemDescription>
						</ItemContent>
					</Item>
				</DropdownMenuItem>
				{onScan && (
					<DropdownMenuItem onSelect={onScan}>
						<Item size="xs">
							<ItemMedia variant="icon">
								<FolderGit2Icon aria-hidden />
							</ItemMedia>
							<ItemContent>
								<ItemTitle>Scan a repository</ItemTitle>
								<ItemDescription>
									Check the default branch with a budget. No feedback is sent.
								</ItemDescription>
							</ItemContent>
						</Item>
					</DropdownMenuItem>
				)}
			</DropdownMenuContent>
		</DropdownMenu>
	);
}
