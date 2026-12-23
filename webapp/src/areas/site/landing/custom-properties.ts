import type { CSSProperties } from "react";

/** An inline style that only hands numbers to a module's rules. */
export type StyleWithCustomProperties = CSSProperties & Record<`--${string}`, string>;
