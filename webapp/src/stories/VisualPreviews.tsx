import {
	Carousel,
	CarouselContent,
	CarouselItem,
	CarouselNext,
	CarouselPrevious,
	CarouselViewport,
} from "@/components/ui/carousel";
import {
	ColorPicker,
	ColorPickerArea,
	ColorPickerEyeDropper,
	ColorPickerInput,
	ColorPickerSlider,
	ColorPickerSwatch,
	ColorPickerSwatches,
	ColorPickerSwatchItem,
} from "@/components/ui/color-picker";
import { Field, FieldLabel } from "@/components/ui/field";
import { Resizable, ResizableHandle, ResizablePanel } from "@/components/ui/resizable";

const labelColors = [
	{ name: "Red", value: "#dc2626" },
	{ name: "Ember", value: "#ea580c" },
	{ name: "Amber", value: "#d97706" },
	{ name: "Green", value: "#16a34a" },
	{ name: "Teal", value: "#0d9488" },
	{ name: "Blue", value: "#2563eb" },
	{ name: "Violet", value: "#7c3aed" },
	{ name: "White", value: "#ffffff" },
];

const reviewTips = [
	{ title: "Explain why", text: "Say what the change makes possible." },
	{ title: "Split the rename", text: "Move names first, then change behavior." },
	{ title: "Show the test", text: "Name the case that failed before." },
];

export const visualPreviews = {
	"Color Picker": (
		<Field className="max-w-64">
			<FieldLabel>Label color</FieldLabel>
			<ColorPicker defaultValue="#ea580c">
				<ColorPickerArea className="h-24" />
				<ColorPickerSlider channel="hue" />
				<div className="flex items-center gap-2">
					<ColorPickerSwatch />
					<ColorPickerInput aria-label="Color code" />
					<ColorPickerEyeDropper />
				</div>
				<ColorPickerSwatches aria-label="Suggested colors">
					{labelColors.map(({ name, value }) => (
						<ColorPickerSwatchItem key={value} value={value} aria-label={name} />
					))}
				</ColorPickerSwatches>
			</ColorPicker>
		</Field>
	),
	Resizable: (
		<Resizable variant="outlined" className="h-32">
			<ResizablePanel defaultSize={45} minSize={30} maxSize={65}>
				<ul className="space-y-1 p-3">
					<li className="truncate">queue.ts</li>
					<li className="truncate">retry.ts</li>
					<li className="truncate">retry.test.ts</li>
				</ul>
			</ResizablePanel>
			<ResizableHandle aria-label="Resize files" />
			<ResizablePanel>
				<p className="p-3 text-muted-foreground">Retries now stop after three attempts.</p>
			</ResizablePanel>
		</Resizable>
	),
	Carousel: (
		<Carousel aria-label="Review tips">
			{({ page, pageCount }) => (
				<>
					<div className="flex items-center gap-2">
						<span className="flex-1 text-muted-foreground tabular-nums">
							{pageCount !== null && <bdi>{`${page} of ${pageCount}`}</bdi>}
						</span>
						<CarouselPrevious />
						<CarouselNext />
					</div>
					<CarouselViewport>
						<CarouselContent>
							{reviewTips.map(({ title, text }) => (
								<CarouselItem key={title}>
									<div className="h-full rounded-lg bg-muted p-3">
										<p className="font-medium">{title}</p>
										<p className="text-muted-foreground">{text}</p>
									</div>
								</CarouselItem>
							))}
						</CarouselContent>
					</CarouselViewport>
				</>
			)}
		</Carousel>
	),
};
