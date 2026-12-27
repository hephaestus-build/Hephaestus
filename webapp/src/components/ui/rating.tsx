import { Rating as RatingPrimitive, RatingItem } from "@ui-sdk/react/rating";
import { StarIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { partClass } from "@/components/ui/part-class";

/**
 * **Use it** to ask how useful a guide or an example was. Label the scale with the question.
 * **Not for** a choice between named answers. Use RadioGroup. Keep ratings about content.
 *
 * The stars preview a pointer choice. Arrow keys change the score. Set `deselectable` to
 * let the reader withdraw a score. A read-only average is one image with a spoken value.
 *
 * [APG radio group](https://www.w3.org/WAI/ARIA/apg/patterns/radio/) · [UI SDK](https://ui-sdk.dev/docs/react/components/rating)
 */
function Rating({ className, ...props }: Omit<ComponentProps<typeof RatingPrimitive>, "children">) {
	return (
		<RatingPrimitive
			className={partClass(
				"inline-flex max-w-full flex-wrap items-center data-disabled:opacity-50",
				className,
			)}
			{...props}
		>
			<RatingItem className="grid size-8 place-items-center rounded-md text-muted-foreground has-focus-visible:outline-2 has-focus-visible:outline-ring motion-safe:transition-transform motion-safe:duration-150 motion-safe:ease-enter motion-safe:active:translate-y-0 motion-safe:data-highlighted:hover:-translate-y-0.5 [&>[role=radio]]:outline-hidden">
				<span aria-hidden className="pointer-events-none relative size-5">
					<StarIcon className="size-5" strokeWidth={1.6} />
					<span className="absolute inset-y-0 start-0 w-[calc(100%*var(--rating-fill))] overflow-hidden text-highlight">
						<StarIcon className="absolute start-0 size-5 fill-current" strokeWidth={1.6} />
					</span>
				</span>
			</RatingItem>
		</RatingPrimitive>
	);
}

export { Rating };
