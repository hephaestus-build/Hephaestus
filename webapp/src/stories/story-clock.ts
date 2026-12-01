/**
 * The one clock reading behind every story's relative timestamps.
 *
 * A hard-coded instant is not an option: it drifts into "8 months ago" as the calendar moves and
 * puts every "expires in …" branch permanently in the past. Reading once per module load rather
 * than once per story keeps two timestamps in the same story consistent with each other and keeps a
 * rendered phrase identical across the stories in one run.
 *
 * Stories only. Component code takes the time from `useNow`, which Storybook replaces with this
 * same reading (`components/common/__mocks__/use-now.ts`). The fixtures and their render therefore
 * agree on the day, even when a long run crosses midnight between the reading and the render.
 */
// oxlint-disable-next-line no-restricted-properties, hephaestus/no-nondeterministic-render -- The single reading the story tree is built on, held here so that no story reads a moving clock itself.
export const STORY_NOW = Date.now();

const MINUTE_MS = 60_000;
const HOUR_MS = 60 * MINUTE_MS;
const DAY_MS = 24 * HOUR_MS;

export const minutesBefore = (minutes: number): Date => new Date(STORY_NOW - minutes * MINUTE_MS);

export const minutesAfter = (minutes: number): Date => new Date(STORY_NOW + minutes * MINUTE_MS);

export const hoursBefore = (hours: number): Date => new Date(STORY_NOW - hours * HOUR_MS);

export const daysBefore = (days: number): Date => new Date(STORY_NOW - days * DAY_MS);

const STORY_DAY_START = new Date(STORY_NOW).setHours(0, 0, 0, 0);

/**
 * `minutes` before the story clock, but never before its local midnight. A story that says "Today"
 * then holds at any time of day, where `minutesBefore` crosses into yesterday just after midnight.
 */
export const earlierToday = (minutes: number): Date =>
	new Date(Math.max(STORY_DAY_START, STORY_NOW - minutes * MINUTE_MS));

export const daysAfter = (days: number): Date => new Date(STORY_NOW + days * DAY_MS);

/** `seconds` after `date`: a finish a known duration after its start, at any distance from the clock. */
export const secondsAfter = (date: Date, seconds: number): Date =>
	new Date(date.getTime() + seconds * 1000);

const STORY_YEAR = new Date(STORY_NOW).getFullYear();

/**
 * A local time on a fixed day of the story clock's year, from `MM-DDTHH:mm`. A dated narrative
 * reads its days without a year only while they share the reader's year, so a fixed year would
 * change every rendered date the January after it.
 */
export const inStoryYear = (monthDayTime: string): Date =>
	new Date(`${STORY_YEAR}-${monthDayTime}`);
