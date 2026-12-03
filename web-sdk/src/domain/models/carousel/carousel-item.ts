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
