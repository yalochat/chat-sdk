// Copyright (c) Yalochat, Inc. All rights reserved.

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { Err, Ok } from '@domain/common/result';
import { ChatMessage } from '@domain/models/chat-message/chat-message';
import {
  ButtonType,
  CarouselMediaType,
  type CarouselMessageRequest,
  FeedbackRating,
  MessageRole,
  MessageStatus,
  ProductMessageRequest_Orientation,
  ResponseStatus,
  type PageInfo,
  type Product,
} from '@domain/models/events/external_channel/in_app/sdk/sdk_message';
import type {
  MessageCallback,
  YaloMessageService,
} from '@data/services/yalo-message/yalo-message-service';
import type { YaloMediaService } from '@data/services/yalo-media/yalo-media-service';
import { YaloMessageRepositoryRemote } from './yalo-message-repository-remote';

const okService = (): {
  service: YaloMessageService;
  emit: (item: unknown) => void;
} => {
  let cb: MessageCallback | undefined;
  return {
    service: {
      sendMessage: vi.fn().mockResolvedValue(new Ok(undefined)),
      subscribe: vi.fn((c: MessageCallback) => {
        cb = c;
      }),
      unsubscribe: vi.fn(() => {
        cb = undefined;
      }),
    },
    emit: (item) => cb?.(item as never),
  };
};

const failingService = (
  error: Error = new Error('send failed')
): YaloMessageService => ({
  sendMessage: vi.fn().mockResolvedValue(new Err(error)),
  subscribe: vi.fn(),
  unsubscribe: vi.fn(),
});

const okMedia = (id = 'media-id'): YaloMediaService => ({
  uploadMedia: vi.fn().mockResolvedValue(new Ok({ id })),
  downloadMedia: vi.fn().mockResolvedValue(new Ok({})),
});

const failingMedia = (
  error: Error = new Error('upload failed')
): YaloMediaService => ({
  uploadMedia: vi.fn().mockResolvedValue(new Err(error)),
  downloadMedia: vi.fn().mockResolvedValue(new Ok({})),
});

const makeMessage = (
  overrides: Partial<ConstructorParameters<typeof ChatMessage>[0]> = {}
) =>
  new ChatMessage({
    id: 1,
    role: 'USER',
    content: 'hello',
    type: 'text',
    status: 'IN_PROGRESS',
    timestamp: new Date('2026-01-01T00:00:00Z'),
    ...overrides,
  });

const protoProduct = (overrides: Partial<Product> = {}): Product => ({
  sku: 'SKU-1',
  name: 'Apples',
  price: 5,
  imagesUrl: ['https://cdn.example.com/a.png'],
  subunits: 1,
  unitStep: 1,
  unitName: '{amount, plural, one {bag} other {bags}}',
  subunitStep: 1,
  unitsAdded: 0,
  subunitsAdded: 0,
  ...overrides,
});

const pageInfo = (overrides: Partial<PageInfo> = {}): PageInfo => ({
  pageSize: 10,
  ...overrides,
});

const textPollItem = (id: string, text: string, date?: Date) => ({
  id,
  userId: 'user-1',
  status: 0,
  date,
  message: {
    correlationId: '',
    timestamp: new Date(),
    textMessageRequest: {
      timestamp: new Date(),
      content: {
        text,
        timestamp: undefined,
        status: 1,
        role: 2,
      },
    },
  },
});

const productPollItem = (
  id: string,
  orientation: ProductMessageRequest_Orientation
) => ({
  id,
  userId: 'user-1',
  status: 0,
  message: {
    correlationId: '',
    timestamp: new Date(),
    productMessageRequest: {
      timestamp: new Date(),
      orientation,
      products: [
        {
          sku: 'SKU-1',
          name: 'Apples',
          price: 5,
          imagesUrl: ['https://cdn.example.com/a.png'],
          salePrice: 4,
          subunits: 1,
          unitStep: 1,
          unitName: '{amount, plural, one {bag} other {bags}}',
          subunitStep: 1,
          unitsAdded: 0,
          subunitsAdded: 0,
        },
      ],
    },
  },
});

describe('YaloMessageRepositoryRemote', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  describe('insertMessage', () => {
    it('sends a text SdkMessage via the service and returns Ok with the original message', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const msg = makeMessage({ id: 7, content: 'test content' });

      const result = await repo.insertMessage(msg);

      expect(result.ok).toBe(true);
      if (result.ok) expect(result.value).toBe(msg);
      expect(service.sendMessage).toHaveBeenCalledOnce();
      expect(
        (service.sendMessage as ReturnType<typeof vi.fn>).mock.calls[0][0]
      ).toMatchObject({
        correlationId: '7',
        textMessageRequest: { content: { text: 'test content' } },
      });
    });

    it('returns Err when the service rejects the send', async () => {
      const repo = new YaloMessageRepositoryRemote(
        failingService(new Error('socket closed')),
        okMedia()
      );

      const result = await repo.insertMessage(makeMessage());

      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.error.message).toBe('socket closed');
    });

    it('uploads media before sending a video that has a blob and uses the returned media id', async () => {
      const { service } = okService();
      const media = okMedia('media-123');
      const repo = new YaloMessageRepositoryRemote(service, media);
      const msg = makeMessage({
        type: 'video',
        fileName: 'clip.mp4',
        mediaType: 'video/mp4',
        byteCount: 2048,
        duration: 15,
        blob: new Blob(['fake'], { type: 'video/mp4' }),
      });

      await repo.insertMessage(msg);

      expect(media.uploadMedia).toHaveBeenCalledOnce();
      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        videoMessageRequest: {
          content: {
            mediaUrl: 'media-123',
            mediaType: 'video/mp4',
            byteCount: 2048,
            duration: 15,
            fileName: 'clip.mp4',
          },
        },
      });
    });

    it('returns Err when media upload fails and never sends', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(
        service,
        failingMedia(new Error('upload failed'))
      );
      const msg = makeMessage({
        type: 'image',
        fileName: 'pic.png',
        mediaType: 'image/png',
        byteCount: 100,
        blob: new Blob(['x'], { type: 'image/png' }),
      });

      const result = await repo.insertMessage(msg);

      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.error.message).toBe('upload failed');
      expect(service.sendMessage).not.toHaveBeenCalled();
    });

    it('uses the local file name when there is no blob to upload', async () => {
      const { service } = okService();
      const media = okMedia();
      const repo = new YaloMessageRepositoryRemote(service, media);
      const msg = makeMessage({
        type: 'image',
        fileName: 'remote.png',
        mediaType: 'image/png',
        byteCount: 100,
        content: 'caption',
      });

      await repo.insertMessage(msg);

      expect(media.uploadMedia).not.toHaveBeenCalled();
      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        imageMessageRequest: { content: { mediaUrl: 'remote.png' } },
      });
    });

    it('wraps thrown non-Error values into an Error', async () => {
      const service: YaloMessageService = {
        sendMessage: vi.fn().mockRejectedValue('oops'),
        subscribe: vi.fn(),
        unsubscribe: vi.fn(),
      };
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      const result = await repo.insertMessage(makeMessage());

      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.error.message).toBe('oops');
    });

    it('sends a voice message with amplitudes and duration', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(
        service,
        okMedia('voice-id')
      );
      const msg = makeMessage({
        type: 'voice',
        fileName: 'note.ogg',
        mediaType: 'audio/ogg',
        byteCount: 500,
        amplitudes: [1, 2, 3],
        duration: 12,
        blob: new Blob(['x'], { type: 'audio/ogg' }),
      });

      await repo.insertMessage(msg);

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        voiceNoteMessageRequest: {
          content: {
            mediaUrl: 'voice-id',
            mediaType: 'audio/ogg',
            byteCount: 500,
            fileName: 'note.ogg',
            amplitudesPreview: [1, 2, 3],
            duration: 12,
          },
        },
      });
    });

    it('sends an attachment message with file metadata', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(
        service,
        okMedia('attach-id')
      );
      const msg = makeMessage({
        type: 'attachment',
        fileName: 'doc.pdf',
        content: 'see attached',
        mediaType: 'application/pdf',
        byteCount: 4096,
        blob: new Blob(['x'], { type: 'application/pdf' }),
      });

      await repo.insertMessage(msg);

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        attachmentMessageRequest: {
          content: {
            text: 'see attached',
            mediaUrl: 'attach-id',
            mediaType: 'application/pdf',
            byteCount: 4096,
            fileName: 'doc.pdf',
          },
        },
      });
    });

    it('uses an empty correlationId when the message has no id', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      await repo.insertMessage(makeMessage({ id: undefined }));

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent.correlationId).toBe('');
    });

    it('returns Err for unsupported message types', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      const result = await repo.insertMessage(
        makeMessage({ type: 'product', content: '' })
      );

      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.error.message).toBe('UnimplementedError');
      expect(service.sendMessage).not.toHaveBeenCalled();
    });
  });

  describe('cart and promotion commands', () => {
    it('sends an updateCartProductRequest with absolute units and subunits', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      const result = await repo.updateCartProduct('SKU-1', 3, 4);

      expect(result.ok).toBe(true);
      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        updateCartProductRequest: { sku: 'SKU-1', units: 3, subunits: 4 },
      });
      expect(sent.updateCartProductRequest.timestamp).toBeInstanceOf(Date);
      expect(sent.correlationId).toMatch(/^update-cart-product-SKU-1-/);
    });

    it('omits subunits from updateCartProductRequest when not provided', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      await repo.updateCartProduct('SKU-1', 2);

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent.updateCartProductRequest.subunits).toBeUndefined();
    });

    it('sends a clearCartRequest with a timestamp', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      await repo.clearCart();

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent.clearCartRequest).toBeDefined();
      expect(sent.clearCartRequest.timestamp).toBeInstanceOf(Date);
    });

    it('sends a guidanceCardRequest with target id and context', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      const result = await repo.requestGuidanceCard(
        'chat-mount',
        'product-page'
      );

      expect(result.ok).toBe(true);
      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        guidanceCardRequest: {
          targetId: 'chat-mount',
          context: 'product-page',
        },
      });
      expect(sent.guidanceCardRequest.timestamp).toBeInstanceOf(Date);
      expect(sent.correlationId).toMatch(/^guidance-card-/);
    });

    it('omits targetId and context when not provided', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      await repo.requestGuidanceCard();

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent.guidanceCardRequest.targetId).toBeUndefined();
      expect(sent.guidanceCardRequest.context).toBeUndefined();
    });

    it.each([
      ['thumbsUp', FeedbackRating.FEEDBACK_RATING_THUMBS_UP],
      ['thumbsDown', FeedbackRating.FEEDBACK_RATING_THUMBS_DOWN],
      [undefined, FeedbackRating.FEEDBACK_RATING_CLEARED],
      [null as unknown as undefined, FeedbackRating.FEEDBACK_RATING_CLEARED],
    ] as const)(
      'sends a messageFeedbackRequest for %s feedback',
      async (feedback, rating) => {
        const { service } = okService();
        const repo = new YaloMessageRepositoryRemote(service, okMedia());

        const result = await repo.sendMessageFeedback('wi-1', feedback);

        expect(result.ok).toBe(true);
        const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
          .calls[0][0];
        expect(sent).toMatchObject({
          correlationId: expect.stringMatching(/^message-feedback-wi-1-/),
          messageFeedbackRequest: {
            messageId: 'wi-1',
            rating,
            timestamp: expect.any(Date),
          },
        });
      }
    );

    it.each([
      'thumbsUp',
      'thumbsDown',
      undefined,
      null as unknown as undefined,
    ] as const)(
      'never sends FEEDBACK_RATING_UNSPECIFIED for %s feedback',
      async (feedback) => {
        const { service } = okService();
        const repo = new YaloMessageRepositoryRemote(service, okMedia());

        await repo.sendMessageFeedback('wi-1', feedback);

        const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
          .calls[0][0];
        expect(sent.messageFeedbackRequest.rating).not.toBe(
          FeedbackRating.FEEDBACK_RATING_UNSPECIFIED
        );
      }
    );

    it('returns the error when sending the message feedback fails', async () => {
      const repo = new YaloMessageRepositoryRemote(failingService(), okMedia());

      const result = await repo.sendMessageFeedback('wi-1', 'thumbsUp');

      expect(result.ok).toBe(false);
    });

    it('sends an addPromotionRequest with the promotion id', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      await repo.addPromotion('PROMO-1');

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        addPromotionRequest: { promotionId: 'PROMO-1' },
      });
    });

    it('propagates send failures from cart commands', async () => {
      const repo = new YaloMessageRepositoryRemote(
        failingService(new Error('socket closed')),
        okMedia()
      );

      const result = await repo.updateCartProduct('SKU-1', 1);

      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.error.message).toBe('socket closed');
    });
  });

  describe('sendCustomCommandResponse', () => {
    it('sends a success customCommandResponse echoing the correlation id', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      const result = await repo.sendCustomCommandResponse(
        'corr-1',
        'success',
        '{"ok":true}'
      );

      expect(result.ok).toBe(true);
      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        correlationId: 'corr-1',
        customCommandResponse: {
          status: ResponseStatus.RESPONSE_STATUS_SUCCESS,
          payload: '{"ok":true}',
        },
      });
      expect(sent.customCommandResponse.timestamp).toBeInstanceOf(Date);
    });

    it('maps an error status to RESPONSE_STATUS_ERROR', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      await repo.sendCustomCommandResponse('corr-2', 'error', '');

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent.customCommandResponse.status).toBe(
        ResponseStatus.RESPONSE_STATUS_ERROR
      );
    });

    it('propagates send failures', async () => {
      const repo = new YaloMessageRepositoryRemote(
        failingService(new Error('socket closed')),
        okMedia()
      );

      const result = await repo.sendCustomCommandResponse(
        'corr-3',
        'success',
        ''
      );

      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.error.message).toBe('socket closed');
    });
  });

  describe('sendGetCartResponse', () => {
    it('sends a success getCartResponse echoing the correlation id', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const products = [protoProduct()];
      const info = pageInfo({ nextCursor: 'next' });

      const result = await repo.sendGetCartResponse(
        'cart-1',
        'success',
        products,
        info
      );

      expect(result.ok).toBe(true);
      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        correlationId: 'cart-1',
        getCartResponse: {
          status: ResponseStatus.RESPONSE_STATUS_SUCCESS,
          products,
          pageInfo: info,
        },
      });
      expect(sent.getCartResponse.timestamp).toBeInstanceOf(Date);
    });

    it('maps an error status to RESPONSE_STATUS_ERROR with no products', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      await repo.sendGetCartResponse('cart-2', 'error', []);

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent.getCartResponse).toMatchObject({
        status: ResponseStatus.RESPONSE_STATUS_ERROR,
        products: [],
      });
    });

    it('propagates send failures', async () => {
      const repo = new YaloMessageRepositoryRemote(
        failingService(new Error('socket closed')),
        okMedia()
      );

      const result = await repo.sendGetCartResponse('cart-3', 'success', []);

      expect(result.ok).toBe(false);
      if (!result.ok) {
        expect(result.error.message).toBe('socket closed');
      }
    });
  });

  describe('sendUpdateCartProductResponse', () => {
    it('sends a success updateCartProductResponse echoing the correlation id', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      const result = await repo.sendUpdateCartProductResponse(
        'update-1',
        'success'
      );

      expect(result.ok).toBe(true);
      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent).toMatchObject({
        correlationId: 'update-1',
        updateCartProductResponse: {
          status: ResponseStatus.RESPONSE_STATUS_SUCCESS,
        },
      });
      expect(sent.updateCartProductResponse.timestamp).toBeInstanceOf(Date);
    });

    it('maps an error status to RESPONSE_STATUS_ERROR', async () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      await repo.sendUpdateCartProductResponse('update-2', 'error');

      const sent = (service.sendMessage as ReturnType<typeof vi.fn>).mock
        .calls[0][0];
      expect(sent.updateCartProductResponse).toMatchObject({
        status: ResponseStatus.RESPONSE_STATUS_ERROR,
      });
    });

    it('propagates send failures', async () => {
      const repo = new YaloMessageRepositoryRemote(
        failingService(new Error('socket closed')),
        okMedia()
      );

      const result = await repo.sendUpdateCartProductResponse(
        'update-3',
        'success'
      );

      expect(result.ok).toBe(false);
      if (!result.ok) {
        expect(result.error.message).toBe('socket closed');
      }
    });
  });

  describe('subscribeToMessages', () => {
    it('subscribes to the service exactly once', () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      repo.subscribeToMessages(vi.fn());

      expect(service.subscribe).toHaveBeenCalledOnce();
    });

    it('translates a text frame into a ChatMessage and forwards it', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      const date = new Date('2026-06-01T12:00:00Z');
      emit(textPollItem('msg-1', 'Hi there', date));

      expect(callback).toHaveBeenCalledOnce();
      const [messages] = callback.mock.calls[0];
      expect(messages).toHaveLength(1);
      expect(messages[0]).toBeInstanceOf(ChatMessage);
      expect(messages[0]).toMatchObject({
        type: 'text',
        role: 'AGENT',
        content: 'Hi there',
        wiId: 'msg-1',
        timestamp: date,
      });
    });

    it('forwards a customCommandRequest frame as the raw SdkMessage', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'cmd-1',
        userId: 'u',
        status: 0,
        message: {
          correlationId: 'corr-9',
          timestamp: new Date(),
          customCommandRequest: {
            commandId: 'refreshCatalog',
            payload: '{"region":"mx"}',
            timestamp: undefined,
          },
        },
      });

      expect(callback).toHaveBeenCalledOnce();
      expect(callback.mock.calls[0][0]).toMatchObject({
        correlationId: 'corr-9',
        customCommandRequest: {
          commandId: 'refreshCatalog',
          payload: '{"region":"mx"}',
        },
      });
    });

    it('forwards a getCartRequest frame as the raw SdkMessage', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'cart-cmd-1',
        userId: 'u',
        status: 0,
        message: {
          correlationId: 'corr-cart',
          timestamp: new Date(),
          getCartRequest: {
            timestamp: undefined,
            cursor: undefined,
            pageSize: 10,
          },
        },
      });

      expect(callback).toHaveBeenCalledOnce();
      expect(callback.mock.calls[0][0]).toMatchObject({
        correlationId: 'corr-cart',
        getCartRequest: {
          pageSize: 10,
        },
      });
    });

    it('forwards an updateCartProductRequest frame as the raw SdkMessage', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'update-cmd-1',
        userId: 'u',
        status: 0,
        message: {
          correlationId: 'corr-update',
          timestamp: new Date(),
          updateCartProductRequest: {
            sku: 'SKU-1',
            units: 2,
            subunits: undefined,
            timestamp: undefined,
          },
        },
      });

      expect(callback).toHaveBeenCalledOnce();
      expect(callback.mock.calls[0][0]).toMatchObject({
        correlationId: 'corr-update',
        updateCartProductRequest: {
          sku: 'SKU-1',
          units: 2,
        },
      });
    });

    it('skips frames whose message body is missing or unrecognized', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({ id: 'no-msg', userId: 'u', status: 0 });
      emit({
        id: 'unknown',
        userId: 'u',
        status: 0,
        message: { correlationId: '', timestamp: new Date() },
      });

      expect(callback).not.toHaveBeenCalled();
    });

    it('parses header, footer, and buttons from text frames', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'txt-hfb',
        userId: 'u',
        status: 0,
        message: {
          correlationId: '',
          timestamp: new Date(),
          textMessageRequest: {
            timestamp: new Date(),
            header: 'Choose',
            footer: 'Powered by Yalo',
            buttons: [
              { text: 'Yes', buttonType: 0 },
              { text: 'Open', buttonType: 2, url: 'https://example.com' },
            ],
            content: {
              text: 'Pick one',
              timestamp: undefined,
              status: 1,
              role: 2,
            },
          },
        },
      });

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'text',
        role: 'AGENT',
        content: 'Pick one',
        header: 'Choose',
        footer: 'Powered by Yalo',
        buttons: [
          { text: 'Yes', type: 'reply' },
          { text: 'Open', type: 'link', url: 'https://example.com' },
        ],
      });
    });

    it('translates vertical product frames into ChatMessage.product', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit(
        productPollItem(
          'prod-1',
          ProductMessageRequest_Orientation.ORIENTATION_VERTICAL
        )
      );

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'product',
        role: 'AGENT',
        wiId: 'prod-1',
        products: [{ sku: 'SKU-1', name: 'Apples', price: 5 }],
      });
    });

    it('translates an imageMessageRequest preferring mediaUrl over fileName', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'img-1',
        userId: 'u',
        status: 0,
        date: new Date('2026-02-02T00:00:00Z'),
        message: {
          correlationId: '',
          timestamp: new Date(),
          imageMessageRequest: {
            timestamp: new Date(),
            buttons: [],
            content: {
              text: 'caption',
              timestamp: undefined,
              status: MessageStatus.MESSAGE_STATUS_SENT,
              role: MessageRole.MESSAGE_ROLE_AGENT,
              mediaUrl: 'https://cdn/img.png',
              mediaType: 'image/png',
              byteCount: 1000,
              fileName: 'fallback.png',
            },
          },
        },
      });

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'image',
        content: 'caption',
        fileName: 'https://cdn/img.png',
        mediaType: 'image/png',
        byteCount: 1000,
      });
    });

    it('falls back to fileName when image mediaUrl is empty', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'img-2',
        userId: 'u',
        status: 0,
        message: {
          correlationId: '',
          timestamp: new Date(),
          imageMessageRequest: {
            timestamp: new Date(),
            buttons: [],
            content: {
              text: undefined,
              timestamp: undefined,
              status: MessageStatus.MESSAGE_STATUS_SENT,
              role: MessageRole.MESSAGE_ROLE_AGENT,
              mediaUrl: '',
              mediaType: 'image/png',
              byteCount: 0,
              fileName: 'local.png',
            },
          },
        },
      });

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'image',
        fileName: 'local.png',
        content: '',
      });
    });

    it('translates a voiceNoteMessageRequest into a voice ChatMessage', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'voice-1',
        userId: 'u',
        status: 0,
        message: {
          correlationId: '',
          timestamp: new Date(),
          voiceNoteMessageRequest: {
            timestamp: new Date(),
            buttons: [],
            content: {
              timestamp: undefined,
              status: MessageStatus.MESSAGE_STATUS_SENT,
              role: MessageRole.MESSAGE_ROLE_AGENT,
              mediaUrl: 'voice.ogg',
              mediaType: 'audio/ogg',
              byteCount: 200,
              fileName: 'voice.ogg',
              amplitudesPreview: [0, 5, 9],
              duration: 7,
            },
          },
        },
      });

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'voice',
        fileName: 'voice.ogg',
        amplitudes: [0, 5, 9],
        duration: 7,
        mediaType: 'audio/ogg',
        byteCount: 200,
      });
    });

    it('translates a videoMessageRequest into a video ChatMessage', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'video-1',
        userId: 'u',
        status: 0,
        message: {
          correlationId: '',
          timestamp: new Date(),
          videoMessageRequest: {
            timestamp: new Date(),
            buttons: [],
            content: {
              text: 'a clip',
              timestamp: undefined,
              status: MessageStatus.MESSAGE_STATUS_SENT,
              role: MessageRole.MESSAGE_ROLE_AGENT,
              mediaUrl: 'https://cdn/v.mp4',
              mediaType: 'video/mp4',
              byteCount: 2048,
              fileName: 'fallback.mp4',
              duration: 30,
            },
          },
        },
      });

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'video',
        content: 'a clip',
        fileName: 'https://cdn/v.mp4',
        duration: 30,
        mediaType: 'video/mp4',
        byteCount: 2048,
      });
    });

    it('translates an attachmentMessageRequest into an attachment ChatMessage', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'att-1',
        userId: 'u',
        status: 0,
        message: {
          correlationId: '',
          timestamp: new Date(),
          attachmentMessageRequest: {
            timestamp: new Date(),
            buttons: [],
            content: {
              text: 'see file',
              timestamp: undefined,
              status: MessageStatus.MESSAGE_STATUS_SENT,
              role: MessageRole.MESSAGE_ROLE_AGENT,
              mediaUrl: 'https://cdn/doc.pdf',
              mediaType: 'application/pdf',
              byteCount: 4096,
              fileName: 'doc.pdf',
            },
          },
        },
      });

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'attachment',
        content: 'see file',
        fileName: 'https://cdn/doc.pdf',
        mediaType: 'application/pdf',
        byteCount: 4096,
      });
    });

    it('falls back to current time when the frame has no date', () => {
      vi.useRealTimers();
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      const before = Date.now();
      emit(textPollItem('msg-no-date', 'no date'));
      const after = Date.now();

      const received = callback.mock.calls[0][0][0];
      expect(received.timestamp.getTime()).toBeGreaterThanOrEqual(before);
      expect(received.timestamp.getTime()).toBeLessThanOrEqual(after);
    });

    it('maps postback buttons and defaults unrecognized button types to reply', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'btn-mix',
        userId: 'u',
        status: 0,
        message: {
          correlationId: '',
          timestamp: new Date(),
          textMessageRequest: {
            timestamp: new Date(),
            buttons: [
              { text: 'Back', buttonType: ButtonType.BUTTON_TYPE_POSTBACK },
              { text: 'Mystery', buttonType: ButtonType.UNRECOGNIZED },
            ],
            content: {
              text: 'hi',
              timestamp: undefined,
              status: MessageStatus.MESSAGE_STATUS_SENT,
              role: MessageRole.MESSAGE_ROLE_AGENT,
            },
          },
        },
      });

      expect(callback.mock.calls[0][0][0].buttons).toEqual([
        { text: 'Back', type: 'postback', url: undefined },
        { text: 'Mystery', type: 'reply', url: undefined },
      ]);
    });

    it('translates a chatStatusRequest into a chat-status ChatMessage with the status text', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'status-1',
        userId: 'u',
        status: 0,
        date: new Date('2026-03-03T00:00:00Z'),
        message: {
          correlationId: '',
          timestamp: new Date(),
          chatStatusRequest: {
            status: 'Agent is typing',
            timestamp: undefined,
          },
        },
      });

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'chat-status',
        role: 'AGENT',
        content: 'Agent is typing',
        wiId: 'status-1',
      });
    });

    it('translates an empty chatStatusRequest status into a chat-status ChatMessage with empty content', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'status-2',
        userId: 'u',
        status: 0,
        message: {
          correlationId: '',
          timestamp: new Date(),
          chatStatusRequest: {
            status: '',
            timestamp: undefined,
          },
        },
      });

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'chat-status',
        role: 'AGENT',
        content: '',
      });
    });

    it('translates a productConfirmationMessageRequest into a productConfirmation ChatMessage', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'pc-1',
        userId: 'u',
        status: 0,
        message: {
          correlationId: '',
          timestamp: new Date(),
          productConfirmationMessageRequest: {
            sku: 'SKU-1',
            timestamp: undefined,
            units: 3,
            subunits: 2,
            header: 'Added to cart',
            body: 'You have 3 bags',
            footer: 'Tap to undo',
            button: {
              text: 'Continue',
              buttonType: ButtonType.BUTTON_TYPE_REPLY,
            },
          },
        },
      });

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'productConfirmation',
        role: 'AGENT',
        wiId: 'pc-1',
        header: 'Added to cart',
        content: 'You have 3 bags',
        footer: 'Tap to undo',
        buttons: [{ text: 'Continue' }],
        products: [
          {
            sku: 'SKU-1',
            name: '',
            price: 0,
            unitName: '',
            unitsAdded: 3,
            subunitsAdded: 2,
          },
        ],
      });

      const message = callback.mock.calls[0][0][0] as ChatMessage;
      expect(message.buttons[0].type).toBeUndefined();
    });

    it('omits subunits on the confirmed product when not provided', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit({
        id: 'pc-2',
        userId: 'u',
        status: 0,
        message: {
          correlationId: '',
          timestamp: new Date(),
          productConfirmationMessageRequest: {
            sku: 'SKU-2',
            timestamp: undefined,
            units: 1,
            header: 'h',
            body: 'b',
            footer: 'f',
            button: {
              text: 'OK',
              buttonType: ButtonType.BUTTON_TYPE_REPLY,
            },
          },
        },
      });

      const message = callback.mock.calls[0][0][0] as ChatMessage;
      expect(message.products[0]).toMatchObject({
        sku: 'SKU-2',
        unitsAdded: 1,
        subunitsAdded: 0,
      });
    });

    it('translates horizontal product frames into ChatMessage.productCarousel', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit(
        productPollItem(
          'car-1',
          ProductMessageRequest_Orientation.ORIENTATION_HORIZONTAL
        )
      );

      expect(callback.mock.calls[0][0][0]).toMatchObject({
        type: 'productCarousel',
        role: 'AGENT',
        wiId: 'car-1',
      });
    });

    describe('carousel frames', () => {
      const emitCarousel = (
        carouselMessageRequest: Partial<CarouselMessageRequest>
      ): ChatMessage => {
        const { service, emit } = okService();
        const repo = new YaloMessageRepositoryRemote(service, okMedia());
        const callback = vi.fn();
        repo.subscribeToMessages(callback);
        emit({
          id: 'carousel-1',
          userId: 'u',
          status: 0,
          message: {
            correlationId: '',
            timestamp: new Date(),
            carouselMessageRequest: {
              timestamp: undefined,
              items: [],
              ...carouselMessageRequest,
            },
          },
        });
        return callback.mock.calls[0][0][0] as ChatMessage;
      };

      it('translates a carousel into a carousel ChatMessage', () => {
        const message = emitCarousel({
          header: 'Best sellers',
          body: 'Swipe to see more',
          footer: 'Prices include VAT',
          items: [
            {
              title: 'Cola',
              media: {
                type: CarouselMediaType.CAROUSEL_MEDIA_TYPE_IMAGE,
                url: 'https://cdn.example.com/cola.jpg',
                widthPixels: 800,
                heightPixels: 600,
              },
              buttons: [
                {
                  text: 'Add to cart',
                  buttonType: ButtonType.BUTTON_TYPE_POSTBACK,
                },
                {
                  text: 'View details',
                  buttonType: ButtonType.BUTTON_TYPE_LINK,
                  url: 'https://shop.example.com/cola',
                },
              ],
            },
            {
              title: 'Promo',
              media: {
                type: CarouselMediaType.CAROUSEL_MEDIA_TYPE_VIDEO,
                url: 'https://cdn.example.com/promo.mp4',
              },
              buttons: [],
            },
          ],
        });

        expect(message).toMatchObject({
          type: 'carousel',
          role: 'AGENT',
          wiId: 'carousel-1',
          header: 'Best sellers',
          content: 'Swipe to see more',
          footer: 'Prices include VAT',
          carouselItems: [
            {
              title: 'Cola',
              media: {
                type: 'image',
                url: 'https://cdn.example.com/cola.jpg',
                widthPixels: 800,
                heightPixels: 600,
              },
              buttons: [
                { text: 'Add to cart', type: 'postback' },
                {
                  text: 'View details',
                  type: 'link',
                  url: 'https://shop.example.com/cola',
                },
              ],
            },
            {
              title: 'Promo',
              media: {
                type: 'video',
                url: 'https://cdn.example.com/promo.mp4',
              },
            },
          ],
        });
      });

      it('drops media without a known type or url', () => {
        const message = emitCarousel({
          items: [
            {
              title: 'Unknown',
              media: {
                type: CarouselMediaType.CAROUSEL_MEDIA_TYPE_UNSPECIFIED,
                url: 'https://cdn.example.com/a.jpg',
              },
              buttons: [],
            },
            {
              title: 'No url',
              media: {
                type: CarouselMediaType.CAROUSEL_MEDIA_TYPE_IMAGE,
                url: '',
              },
              buttons: [],
            },
            { title: 'No media', media: undefined, buttons: [] },
          ],
        });

        expect(message.carouselItems.map((item) => item.media)).toEqual([
          undefined,
          undefined,
          undefined,
        ]);
      });

      it('translates an empty carousel without text', () => {
        const message = emitCarousel({});

        expect(message).toMatchObject({
          type: 'carousel',
          content: '',
          carouselItems: [],
        });
      });
    });
  });

  describe('unsubscribeMessages', () => {
    it('unsubscribes from the underlying service', () => {
      const { service } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());

      repo.subscribeToMessages(vi.fn());
      repo.unsubscribeMessages();

      expect(service.unsubscribe).toHaveBeenCalledOnce();
    });
  });

  describe('chat-status timeout', () => {
    const statusPollItem = (id: string, status: string) => ({
      id,
      userId: 'u',
      status: 0,
      message: {
        correlationId: '',
        timestamp: new Date(),
        chatStatusRequest: { status, timestamp: undefined },
      },
    });

    it('emits an empty chat-status after 15s when the backend goes silent', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit(statusPollItem('status-1', 'Agent is typing'));
      expect(callback).toHaveBeenCalledTimes(1);

      vi.advanceTimersByTime(15000);

      expect(callback).toHaveBeenCalledTimes(2);
      expect(callback.mock.calls[1][0][0]).toMatchObject({
        type: 'chat-status',
        content: '',
      });
    });

    it('does not emit an empty chat-status before the timeout elapses', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit(statusPollItem('status-1', 'Agent is typing'));
      vi.advanceTimersByTime(14999);

      expect(callback).toHaveBeenCalledTimes(1);
    });

    it('cancels the timeout when another message arrives', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit(statusPollItem('status-1', 'Agent is typing'));
      vi.advanceTimersByTime(10000);
      emit(textPollItem('msg-1', 'hi'));
      vi.advanceTimersByTime(20000);

      expect(callback).toHaveBeenCalledTimes(2);
      expect(callback.mock.calls[1][0][0]).toMatchObject({ type: 'text' });
    });

    it('does not arm a timer for an empty chat-status', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit(statusPollItem('status-1', ''));
      vi.advanceTimersByTime(30000);

      expect(callback).toHaveBeenCalledTimes(1);
    });

    it('resets the timeout when a new non-empty chat-status arrives', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit(statusPollItem('status-1', 'Agent is typing'));
      vi.advanceTimersByTime(10000);
      emit(statusPollItem('status-2', 'Still typing'));
      vi.advanceTimersByTime(10000);

      expect(callback).toHaveBeenCalledTimes(2);

      vi.advanceTimersByTime(5000);

      expect(callback).toHaveBeenCalledTimes(3);
      expect(callback.mock.calls[2][0][0]).toMatchObject({
        type: 'chat-status',
        content: '',
      });
    });

    it('honors a custom timeout passed to the constructor', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia(), 5000);
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit(statusPollItem('status-1', 'Agent is typing'));
      vi.advanceTimersByTime(5000);

      expect(callback).toHaveBeenCalledTimes(2);
      expect(callback.mock.calls[1][0][0]).toMatchObject({
        type: 'chat-status',
        content: '',
      });
    });

    it('clears a pending chat-status timer on unsubscribe', () => {
      const { service, emit } = okService();
      const repo = new YaloMessageRepositoryRemote(service, okMedia());
      const callback = vi.fn();
      repo.subscribeToMessages(callback);

      emit(statusPollItem('status-1', 'Agent is typing'));
      repo.unsubscribeMessages();
      vi.advanceTimersByTime(30000);

      expect(callback).toHaveBeenCalledTimes(1);
    });
  });
});
