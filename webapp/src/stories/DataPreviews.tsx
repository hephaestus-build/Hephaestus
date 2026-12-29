import {
	CheckCircle2Icon,
	CircleXIcon,
	TriangleAlertIcon,
	FileTextIcon,
	InboxIcon,
	PaperclipIcon,
	RotateCcwIcon,
} from "lucide-react";
import { useState } from "react";
import { Bar, BarChart, CartesianGrid, XAxis } from "recharts";

import alice from "@/assets/alice_developer.jpg";
import bob from "@/assets/bob_builder.jpg";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import {
	Avatar,
	AvatarFallback,
	AvatarGroup,
	AvatarGroupCount,
	AvatarImage,
} from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { Bubble, BubbleContent, BubbleGroup } from "@/components/ui/bubble";
import { Button } from "@/components/ui/button";
import { Card, CardAction, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { ChartContainer, ChartTooltip, ChartTooltipContent } from "@/components/ui/chart";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockHeader,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { Empty, EmptyHeader, EmptyMedia, EmptyTitle } from "@/components/ui/empty";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Kbd, KbdGroup } from "@/components/ui/kbd";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Marker, MarkerContent, MarkerIcon } from "@/components/ui/marker";
import { Message, MessageAvatar, MessageContent, MessageHeader } from "@/components/ui/message";
import {
	MessageScroller,
	MessageScrollerButton,
	MessageScrollerContent,
	MessageScrollerItem,
	MessageScrollerProvider,
	MessageScrollerViewport,
} from "@/components/ui/message-scroller";
import { Meter, MeterLabel, MeterSegments, MeterTrack, MeterValue } from "@/components/ui/meter";
import {
	Progress,
	ProgressIndicator,
	ProgressLabel,
	ProgressTrack,
	ProgressValue,
} from "@/components/ui/progress";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import { Switch } from "@/components/ui/switch";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import {
	Timeline,
	TimelineConnector,
	TimelineItem,
	TimelineMarker,
	TimelineTime,
	TimelineTitle,
} from "@/components/ui/timeline";

function FilesReviewed() {
	const [done, setDone] = useState(3);
	return (
		<div className="w-full space-y-3">
			<Progress value={done} max={5} getValueLabel={() => `${done} of 5 files reviewed`}>
				<ProgressLabel>Files reviewed</ProgressLabel>
				<ProgressValue />
				<ProgressTrack>
					<ProgressIndicator />
				</ProgressTrack>
			</Progress>
			<Button variant="outline" size="sm" onClick={() => setDone(done === 5 ? 0 : done + 1)}>
				{done === 5 ? (
					<>
						<RotateCcwIcon aria-hidden />
						Reset
					</>
				) : (
					"Review next file"
				)}
			</Button>
		</div>
	);
}

const source = "export const limits = {\n  reviews: 10,\n};";
const days = [
	{ day: "Mon", count: 2 },
	{ day: "Tue", count: 4 },
	{ day: "Wed", count: 3 },
	{ day: "Thu", count: 6 },
	{ day: "Fri", count: 5 },
];
const thread = [
	"Which test failed?",
	"The sign-in test.",
	"What changed?",
	"Sessions now expire.",
	"I'll check the timeout.",
];

export const dataPreviews = {
	"Copy Button": (
		<div className="flex items-center gap-2">
			<code className="text-sm">atlas/dashboard</code>
			<CopyButton aria-label="Copy repository name" value="atlas/dashboard" />
		</div>
	),
	Alert: (
		<Alert variant="success">
			<CheckCircle2Icon aria-hidden />
			<AlertTitle>Draft saved</AlertTitle>
			<AlertDescription>You can return to it later.</AlertDescription>
		</Alert>
	),
	Avatar: (
		<AvatarGroup role="group" aria-label="Reviewers">
			<Avatar size="lg">
				<AvatarImage alt="Alice Developer" src={alice} />
				<AvatarFallback role="img" aria-label="Alice Developer">
					AD
				</AvatarFallback>
			</Avatar>
			<Avatar size="lg">
				<AvatarImage alt="Bob Builder" src={bob} />
				<AvatarFallback role="img" aria-label="Bob Builder">
					BB
				</AvatarFallback>
			</Avatar>
			<Avatar size="lg">
				<AvatarFallback role="img" aria-label="Maya Kim">
					MK
				</AvatarFallback>
			</Avatar>
			<AvatarGroupCount>+2</AvatarGroupCount>
		</AvatarGroup>
	),
	Badge: (
		<div className="flex flex-wrap justify-center gap-2">
			<Badge variant="success">
				<CheckCircle2Icon aria-hidden />
				Passed
			</Badge>
			<Badge variant="warning">
				<TriangleAlertIcon aria-hidden />
				Warning
			</Badge>
			<Badge variant="destructive">
				<CircleXIcon aria-hidden />
				Failed
			</Badge>
		</div>
	),
	Bubble: (
		<BubbleGroup className="w-full">
			<Bubble align="end">
				<BubbleContent>Where should I start?</BubbleContent>
			</Bubble>
			<Bubble variant="muted">
				<BubbleContent>Try one small change.</BubbleContent>
			</Bubble>
		</BubbleGroup>
	),
	Card: (
		<Card size="sm" className="w-full">
			<CardHeader>
				<CardTitle>Practice reminder</CardTitle>
				<CardAction>
					<Switch aria-label="Practice reminder" defaultChecked />
				</CardAction>
				<CardDescription>Every Monday at 9 am</CardDescription>
			</CardHeader>
		</Card>
	),
	Chart: (
		<ChartContainer
			role="figure"
			aria-label={`Reviews by day. ${days.map(({ day, count }) => `${day} ${count}`).join(", ")}.`}
			className="w-full max-w-56"
			config={{ count: { label: "Reviews", color: "var(--color-chart-1)" } }}
		>
			<BarChart data={days} accessibilityLayer title="Reviews by day">
				<CartesianGrid vertical={false} />
				<ChartTooltip isAnimationActive={false} content={<ChartTooltipContent />} />
				<XAxis dataKey="day" tickLine={false} axisLine={false} interval={0} />
				<Bar
					dataKey="count"
					fill="var(--series-count)"
					maxBarSize={24}
					isAnimationActive={false}
					radius={[4, 4, 0, 0]}
				/>
			</BarChart>
		</ChartContainer>
	),
	"Code Block": (
		<CodeBlock size="sm">
			<CodeBlockHeader>
				<CodeBlockTitle>
					<FileTextIcon aria-hidden />
					config.ts
				</CodeBlockTitle>
				<CodeBlockActions>
					<CopyButton value={source} />
				</CodeBlockActions>
			</CodeBlockHeader>
			<CodeBlockContent wrap lineNumbers>
				{source}
			</CodeBlockContent>
		</CodeBlock>
	),
	Empty: (
		<Empty>
			<EmptyHeader>
				<EmptyMedia variant="icon">
					<InboxIcon aria-hidden />
				</EmptyMedia>
				<EmptyTitle>No unread messages</EmptyTitle>
			</EmptyHeader>
		</Empty>
	),
	"Description List": (
		<DescriptionList>
			<DescriptionListRow label="Workspace">Atlas</DescriptionListRow>
			<DescriptionListRow label="Your role">Member</DescriptionListRow>
		</DescriptionList>
	),
	Item: (
		<Item variant="muted" size="sm">
			<ItemMedia variant="icon">
				<FileTextIcon aria-hidden />
			</ItemMedia>
			<ItemContent>
				<ItemTitle>Review guide</ItemTitle>
				<ItemDescription>Watch for changes</ItemDescription>
			</ItemContent>
			<ItemActions>
				<Switch size="sm" aria-label="Watch review guide for changes" />
			</ItemActions>
		</Item>
	),
	Kbd: (
		<div className="flex flex-wrap items-center gap-2 text-sm">
			Toggle sidebar
			<KbdGroup>
				<Kbd>Ctrl</Kbd>
				<Kbd>B</Kbd>
			</KbdGroup>
		</div>
	),
	Marker: (
		<Marker variant="separator">
			<MarkerContent>Today</MarkerContent>
		</Marker>
	),
	Message: (
		<Message>
			<MessageAvatar>
				<Avatar>
					<AvatarImage alt="" src={alice} />
					<AvatarFallback aria-hidden>AD</AvatarFallback>
				</Avatar>
			</MessageAvatar>
			<MessageHeader>Alice Developer</MessageHeader>
			<MessageContent>
				<Bubble variant="muted">
					<BubbleContent>Here’s the example.</BubbleContent>
				</Bubble>
				<Marker>
					<MarkerIcon>
						<PaperclipIcon aria-hidden />
					</MarkerIcon>
					<MarkerContent>example.ts</MarkerContent>
				</Marker>
			</MessageContent>
		</Message>
	),
	"Message Scroller": (
		<div className="h-32 w-full">
			<MessageScrollerProvider>
				<MessageScroller>
					<MessageScrollerViewport aria-label="Test discussion">
						<MessageScrollerContent className="gap-2">
							{thread.map((text, index) => (
								<MessageScrollerItem key={text} messageId={text} className="flex flex-col">
									<Bubble
										align={index % 2 === 0 ? "end" : "start"}
										variant={index % 2 === 0 ? "default" : "muted"}
									>
										<BubbleContent>{text}</BubbleContent>
									</Bubble>
								</MessageScrollerItem>
							))}
						</MessageScrollerContent>
					</MessageScrollerViewport>
					<MessageScrollerButton />
				</MessageScroller>
			</MessageScrollerProvider>
		</div>
	),
	Meter: (
		<Meter className="w-full" value={6} max={10}>
			<MeterLabel>Storage used</MeterLabel>
			<MeterValue />
			<MeterTrack>
				<MeterSegments />
			</MeterTrack>
		</Meter>
	),
	Progress: <FilesReviewed />,
	Separator: (
		<div className="flex items-center gap-3 text-sm">
			<span>Source</span>
			<Separator orientation="vertical" decorative />
			<span>Preview</span>
		</div>
	),
	"Loading Region": (
		<LoadingRegion label="Loading documents…">
			<div className="grid w-full gap-2">
				<Skeleton className="h-4 w-1/2" />
				<Skeleton className="h-12 w-full" />
			</div>
		</LoadingRegion>
	),
	Skeleton: (
		<div aria-hidden className="flex w-full items-center gap-3">
			<Skeleton className="size-10 shrink-0 rounded-full" />
			<div className="flex flex-1 flex-col gap-2">
				<Skeleton className="h-3 w-2/3" />
				<Skeleton className="h-3 w-full" />
			</div>
		</div>
	),
	Spinner: (
		<div className="flex items-center gap-2 text-sm">
			<Spinner />
			Checking for updates…
		</div>
	),
	Table: (
		<Table aria-label="Reviews by project">
			<TableHeader>
				<TableRow variant="static">
					<TableHead scope="col">Project</TableHead>
					<TableHead scope="col" numeric>
						Reviews
					</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody>
				<TableRow variant="static">
					<TableCell>Atlas</TableCell>
					<TableCell numeric>12</TableCell>
				</TableRow>
				<TableRow variant="static">
					<TableCell>Orbit</TableCell>
					<TableCell numeric>8</TableCell>
				</TableRow>
			</TableBody>
		</Table>
	),
	Timeline: (
		<Timeline aria-label="Draft history" className="w-full">
			<TimelineItem status="complete">
				<TimelineMarker variant="icon">
					<CheckCircle2Icon aria-hidden />
				</TimelineMarker>
				<TimelineConnector />
				<TimelineTitle>Draft created</TimelineTitle>
				<TimelineTime dateTime="2026-11-10T13:08">1:08 pm</TimelineTime>
			</TimelineItem>
			<TimelineItem status="current">
				<TimelineMarker variant="icon">
					<FileTextIcon aria-hidden />
				</TimelineMarker>
				<TimelineTitle>In review</TimelineTitle>
				<TimelineTime dateTime="2026-11-10T14:32">2:32 pm</TimelineTime>
			</TimelineItem>
		</Timeline>
	),
};
