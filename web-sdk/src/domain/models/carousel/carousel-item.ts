// Copyright (c) Yalochat, Inc. All rights reserved.

import type { MessageButton } from '../chat-message/chat-message';

export const CarouselMediaTypes = ['image', 'video'] as const;
export type CarouselMediaType = (typeof CarouselMediaTypes)[number];

// The image or video shown at the top of a carousel card. The sizes are
// only known when the channel sends them.
export type CarouselMedia = {
  readonly type: CarouselMediaType;
  readonly url: string;
  readonly widthPixels?: number;
  readonly heightPixels?: number;
};

// A single card inside a carousel message.
export type CarouselItem = {
  readonly title: string;
  readonly media?: CarouselMedia;
  readonly buttons: MessageButton[];
};

// A carousel can only be shown when it has cards and every card has media.
// Otherwise the whole message is shown as one that could not be displayed.
export function isRenderableCarousel(items: readonly CarouselItem[]): boolean {
  return items.length > 0 && items.every((item) => item.media !== undefined);
}

// Display limits from Meta's interactive media carousel messages, so cards
// stay the same size. They only apply when rendering; stored data is kept.
export const CarouselLimits = {
  maxButtonsPerCard: 2,
  maxTitleCharacters: 160,
  maxTitleLines: 3,
  maxButtonCharacters: 20,
  maxBodyCharacters: 1024,
} as const;

// Cuts text longer than max characters, ending it with an ellipsis so the
// result is still at most max characters long.
export function truncate(text: string, max: number): string {
  const characters = Array.from(text);
  if (characters.length <= max) {
    return text;
  }
  return `${characters
    .slice(0, max - 1)
    .join('')
    .trimEnd()}…`;
}

// The cards shown for a carousel, with text and buttons trimmed to the
// display limits. Every card is shown; the channel decides how many there are.
export function visibleCarouselItems(
  items: readonly CarouselItem[]
): CarouselItem[] {
  return items.map((item) => ({
    ...item,
    title: truncate(item.title, CarouselLimits.maxTitleCharacters),
    buttons: item.buttons
      .slice(0, CarouselLimits.maxButtonsPerCard)
      .map((button) => ({
        ...button,
        text: truncate(button.text, CarouselLimits.maxButtonCharacters),
      })),
  }));
}
