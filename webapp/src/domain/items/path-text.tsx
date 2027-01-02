import { Fragment, type ReactNode } from "react";

/**
 * A file path that can wrap after each slash, so a narrow column does not split a name or a line number.
 * One element holds the parts, because a flex container would make each part an item of its own.
 */
export function pathWithBreaks(path: string): ReactNode {
	return (
		<span>
			{path.split("/").map((part, index) => (
				<Fragment key={index}>
					{index > 0 && (
						<>
							/<wbr />
						</>
					)}
					{part}
				</Fragment>
			))}
		</span>
	);
}
