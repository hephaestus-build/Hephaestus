import type { ComponentProps } from "react";
import type { Glyph } from "@/domain/integrations/contract/define-integration";
// GitLab Inc. · @gitlab/svgs 3.170.0 · See foundations/NOTICE.txt.
import brand from "@/integrations/gitlab/foundations/Brand.module.css";

export function Mark({
	size = 16,
	className,
	"aria-hidden": hidden = true,
}: ComponentProps<Glyph>) {
	return (
		<svg
			viewBox="0 0 25 24"
			width={size}
			height={size}
			className={className}
			aria-hidden={hidden}
			aria-label={hidden ? undefined : "GitLab"}
			role={hidden ? undefined : "img"}
		>
			<path
				d="M24.507 9.5l-.034-.09L21.082.562a.896.896 0 00-1.694.091l-2.29 7.01H7.825L5.535.653a.898.898 0 00-1.694-.09L.451 9.411.416 9.5a6.297 6.297 0 002.09 7.278l.012.01.03.022 5.16 3.867 2.56 1.935 1.554 1.176a1.051 1.051 0 001.268 0l1.555-1.176 2.56-1.935 5.197-3.89.014-.01A6.297 6.297 0 0024.507 9.5z"
				className={brand.red}
			/>
			<path
				d="M24.507 9.5l-.034-.09a11.44 11.44 0 00-4.56 2.051l-7.447 5.632 4.742 3.584 5.197-3.89.014-.01A6.297 6.297 0 0024.507 9.5z"
				className={brand.orange}
			/>
			<path
				d="M7.707 20.677l2.56 1.935 1.555 1.176a1.051 1.051 0 001.268 0l1.555-1.176 2.56-1.935-4.743-3.584-4.755 3.584z"
				className={brand.gold}
			/>
			<path
				d="M5.01 11.461a11.43 11.43 0 00-4.56-2.05L.416 9.5a6.297 6.297 0 002.09 7.278l.012.01.03.022 5.16 3.867 4.745-3.584-7.444-5.632z"
				className={brand.orange}
			/>
		</svg>
	);
}
