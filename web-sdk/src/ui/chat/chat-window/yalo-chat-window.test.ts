// Copyright (c) Yalochat, Inc. All rights reserved.

import type { LitElement } from 'lit';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import './yalo-chat-window';
import type { YaloChatWindow } from './yalo-chat-window';
import YaloChatWindowController from './yalo-chat-window-controller';
import {
  ChatMessage,
  type MessageButton,
} from '@domain/models/chat-message/chat-message';
import { Product } from '@domain/models/product/product';
import { Err, Ok } from '@domain/common/result';
import { ChatMessageRepositoryLocal } from '@data/repositories/chat-message/chat-message-repository-local';
import { TokenRepositoryLocal } from '@data/repositories/token/token-repository-local';
import { YaloMessageRepositoryRemote } from '@data/repositories/yalo-message/yalo-message-repository-remote';
import type { PollCallback } from '@data/repositories/yalo-message/yalo-message-repository';
import {
  SdkMessageAckType,
  type SdkMessage,
  type SdkMessageAck,
} from '@domain/models/events/external_channel/in_app/sdk/sdk_message';

const baseConfig = {
  channelId: 'channel-1',
  organizationId: 'org-1',
  channelName: 'Test Chat',
  target: 'chat-target',
};

const createElement = async (): Promise<YaloChatWindow> => {
  const el = document.createElement('yalo-chat-window') as YaloChatWindow;
  el.config = baseConfig;
  document.body.appendChild(el);
  await el.updateComplete;
  // hostConnected is async wait until it finishes setting up the repositories
  await vi.waitUntil(() => el.yaloMessageRepository !== undefined);
  return el;
};

const getFooter = (el: YaloChatWindow): LitElement =>
  el.shadowRoot?.querySelector('yalo-chat-footer') as unknown as LitElement;

const getMessageList = (
  el: YaloChatWindow
): { chatMessages: ChatMessage[]; isLoading: boolean; isWriting: boolean } =>
  el.shadowRoot?.querySelector('yalo-chat-message-list') as unknown as {
    chatMessages: ChatMessage[];
    isLoading: boolean;
    isWriting: boolean;
  };

const getHeader = (el: YaloChatWindow): { statusMessage: string } =>
  el.shadowRoot?.querySelector('yalo-chat-header') as unknown as {
    statusMessage: string;
  };

const dispatchFromFooter = (
  el: YaloChatWindow,
  type: string,
  detail: unknown
): void => {
  getFooter(el).dispatchEvent(
    new CustomEvent(type, { detail, bubbles: true, composed: true })
  );
};

const dispatchFromList = (
  el: YaloChatWindow,
  type: string,
  detail?: unknown
): void => {
  el.shadowRoot
    ?.querySelector('yalo-chat-message-list')
    ?.dispatchEvent(
      new CustomEvent(type, { detail, bubbles: true, composed: true })
    );
};

const getInput = (el: YaloChatWindow): HTMLElement =>
  getFooter(el).shadowRoot?.querySelector(
    '.chat-input'
  ) as unknown as HTMLElement;

const typeInto = (input: HTMLElement, text: string): void => {
  input.textContent = text;
  input.dispatchEvent(new Event('input', { bubbles: true, composed: true }));
};

const getSendButton = (el: YaloChatWindow): HTMLButtonElement =>
  getFooter(el).shadowRoot?.querySelector(
    '.chat-action-button'
  ) as unknown as HTMLButtonElement;

const DB_NAME = 'YaloChatMessages';

const clearDb = (): Promise<void> =>
  new Promise((resolve, reject) => {
    const open = indexedDB.open(DB_NAME);
    open.onerror = () => reject(open.error);
    open.onsuccess = () => {
      const db = open.result;
      const stores = Array.from(db.objectStoreNames);
      if (stores.length === 0) {
        db.close();
        resolve();
        return;
      }
      const tx = db.transaction(stores, 'readwrite');
      tx.oncomplete = () => {
        db.close();
        resolve();
      };
      tx.onerror = () => {
        db.close();
        reject(tx.error);
      };
      for (const name of stores) {
        tx.objectStore(name).clear();
      }
    };
  });

const openDb = (): Promise<IDBDatabase> =>
  new Promise((resolve, reject) => {
    const request = indexedDB.open(DB_NAME, 1);
    request.onupgradeneeded = () => {
      ChatMessageRepositoryLocal.upgrade(request.result);
      TokenRepositoryLocal.upgrade(request.result);
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });

const readAll = async <T>(
  storeName: string,
  read: (store: IDBObjectStore) => IDBRequest<T>
): Promise<T> => {
  const db = await openDb();
  try {
    return await new Promise<T>((resolve, reject) => {
      const request = read(db.transaction(storeName).objectStore(storeName));
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error);
    });
  } finally {
    db.close();
  }
};

// Stands in for another tab running that session. The controller reads the very
// same lock name to decide whether a session still has an owner.
const holdEphemeralLock = (sessionId: string): Promise<() => void> =>
  new Promise((resolve) => {
    navigator.locks.request(
      `yalo-chat:ephemeral:${sessionId}`,
      () => new Promise<void>((release) => resolve(release))
    );
  });

const countStoredMessages = (): Promise<number> =>
  readAll('chatMessage', (store) => store.count());

const readStoredTokenKeys = (): Promise<IDBValidKey[]> =>
  readAll('session', (store) => store.getAllKeys());

// Writes what a session that went away without any teardown would leave behind:
// a token plus the messages it never got to clear. A legacy record is one from
// a build that predates the ephemeral flag, so it carries no flag at all.
const seedEphemeralSession = async (
  sessionId: string,
  options: { legacy?: boolean } = {}
): Promise<void> => {
  const db = await openDb();
  try {
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction(['session', 'chatMessage'], 'readwrite');
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
      tx.objectStore('session').put(
        {
          accessToken: 'stale-access',
          refreshToken: 'stale-refresh',
          expiresAt: Date.now() - 30 * 24 * 60 * 60 * 1000,
          ...(options.legacy === true ? {} : { ephemeral: true }),
        },
        `token:${sessionId}`
      );
      tx.objectStore('chatMessage').add({
        sessionId,
        role: 'AGENT',
        timestamp: new Date('2026-01-01T00:00:00Z'),
        content: 'abandoned',
      });
    });
  } finally {
    db.close();
  }
};

describe('YaloChatWindow', () => {
  let el: YaloChatWindow;

  beforeEach(async () => {
    el = await createElement();
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    await clearDb();
  });

  describe('open/close', () => {
    it('is closed by default', () => {
      expect(el.open).toBe(false);
      expect(el.hasAttribute('open')).toBe(false);
    });

    it('reflects open attribute when opened', async () => {
      el.open = true;
      await el.updateComplete;
      expect(el.hasAttribute('open')).toBe(true);
    });

    it('removes open attribute when closed', async () => {
      el.open = true;
      await el.updateComplete;
      el.open = false;
      await el.updateComplete;
      expect(el.hasAttribute('open')).toBe(false);
    });

    it('closes and dispatches yalo-chat-close when header close button is clicked', async () => {
      el.open = true;
      await el.updateComplete;

      const header = el.shadowRoot?.querySelector(
        'yalo-chat-header'
      ) as LitElement;
      await header.updateComplete;

      const closed = new Promise<void>((resolve) => {
        el.addEventListener('yalo-chat-close', () => resolve(), { once: true });
      });

      header.shadowRoot
        ?.querySelector<HTMLButtonElement>('.chat-close-btn')
        ?.click();

      await closed;
      expect(el.open).toBe(false);
    });

    it('renders the close button by default', async () => {
      const header = el.shadowRoot?.querySelector(
        'yalo-chat-header'
      ) as LitElement;
      await header.updateComplete;

      expect(
        header.shadowRoot?.querySelector('.chat-close-btn')
      ).not.toBeNull();
    });

    it('hides the close button when config.hideCloseButton is true', async () => {
      document.body.innerHTML = '';
      const hidden = document.createElement(
        'yalo-chat-window'
      ) as YaloChatWindow;
      hidden.config = { ...baseConfig, hideCloseButton: true };
      document.body.appendChild(hidden);
      await vi.waitUntil(() => hidden.yaloMessageRepository !== undefined);

      const header = hidden.shadowRoot?.querySelector(
        'yalo-chat-header'
      ) as LitElement;
      await header.updateComplete;

      expect(header.shadowRoot?.querySelector('.chat-close-btn')).toBeNull();
    });

    it('renders the header by default', async () => {
      expect(el.shadowRoot?.querySelector('yalo-chat-header')).not.toBeNull();
    });

    it('hides the header when config.hideHeader is true', async () => {
      document.body.innerHTML = '';
      const hidden = document.createElement(
        'yalo-chat-window'
      ) as YaloChatWindow;
      hidden.config = { ...baseConfig, hideHeader: true };
      document.body.appendChild(hidden);
      await vi.waitUntil(() => hidden.yaloMessageRepository !== undefined);
      await hidden.updateComplete;

      expect(hidden.shadowRoot?.querySelector('yalo-chat-header')).toBeNull();
    });

    const renderHeaderWith = async (
      yaloWatermark: 'none' | 'header-left' | 'header-right'
    ): Promise<LitElement> => {
      document.body.innerHTML = '';
      const window = document.createElement(
        'yalo-chat-window'
      ) as YaloChatWindow;
      window.config = { ...baseConfig, yaloWatermark };
      document.body.appendChild(window);
      await vi.waitUntil(() => window.yaloMessageRepository !== undefined);
      const header = window.shadowRoot?.querySelector(
        'yalo-chat-header'
      ) as LitElement;
      await header.updateComplete;
      return header;
    };

    const getWatermark = (header: LitElement): HTMLElement | null =>
      header.shadowRoot?.querySelector('.yalo-watermark') ?? null;

    it('shows the by Yalo watermark under the title on the left by default', async () => {
      const header = el.shadowRoot?.querySelector(
        'yalo-chat-header'
      ) as LitElement;
      await header.updateComplete;

      const watermark = getWatermark(header);
      const titleGroup = header.shadowRoot?.querySelector(
        '.chat-header-title-group'
      );
      expect(watermark?.textContent?.trim()).toBe('By Yalo');
      expect(titleGroup?.contains(watermark)).toBe(true);
      expect(getComputedStyle(watermark!).textAlign).toBe('left');
    });

    it('renders the watermark under the title when header-left', async () => {
      const header = await renderHeaderWith('header-left');

      const watermark = getWatermark(header);
      const titleGroup = header.shadowRoot?.querySelector(
        '.chat-header-title-group'
      );
      expect(titleGroup?.contains(watermark)).toBe(true);
      expect(getComputedStyle(watermark!).textAlign).toBe('left');
    });

    it('right aligns the watermark under the title when header-right', async () => {
      const header = await renderHeaderWith('header-right');

      const watermark = getWatermark(header);
      const titleGroup = header.shadowRoot?.querySelector(
        '.chat-header-title-group'
      );
      expect(watermark?.textContent?.trim()).toBe('By Yalo');
      expect(titleGroup?.contains(watermark)).toBe(true);
      expect(getComputedStyle(watermark!).textAlign).toBe('right');
    });

    it('hides the watermark when config.yaloWatermark is none', async () => {
      const header = await renderHeaderWith('none');

      expect(getWatermark(header)).toBeNull();
    });
  });

  describe('sending messages', () => {
    it('emits yalo-chat-send-text-message when send button is clicked', async () => {
      const footer = getFooter(el);
      await footer.updateComplete;

      typeInto(getInput(el), 'Hello world');
      await footer.updateComplete;

      const received = new Promise<ChatMessage>((resolve) => {
        el.addEventListener(
          'yalo-chat-send-text-message',
          (e) => resolve((e as CustomEvent<ChatMessage>).detail),
          { once: true }
        );
      });

      getSendButton(el).click();

      const message = await received;
      expect(message.content).toBe('Hello world');
      expect(message.role).toBe('USER');
      expect(message.type).toBe('text');
      expect(message.status).toBe('IN_PROGRESS');
      expect(message.timestamp).toBeInstanceOf(Date);
    });

    it('clears the input after sending', async () => {
      const footer = getFooter(el);
      await footer.updateComplete;

      const input = getInput(el);
      typeInto(input, 'Hello world');
      await footer.updateComplete;
      getSendButton(el).click();

      expect(input.textContent).toBe('');
    });

    it('does not emit when the input is empty', async () => {
      const footer = getFooter(el);
      await footer.updateComplete;

      let emitted = false;
      el.addEventListener('yalo-chat-send-text-message', () => {
        emitted = true;
      });

      getSendButton(el).click();

      expect(emitted).toBe(false);
    });

    it('does not emit when the input contains only whitespace', async () => {
      const footer = getFooter(el);
      await footer.updateComplete;

      let emitted = false;
      el.addEventListener('yalo-chat-send-text-message', () => {
        emitted = true;
      });

      typeInto(getInput(el), '   ');
      getSendButton(el).click();

      expect(emitted).toBe(false);
    });

    it('emits on Enter key', async () => {
      const footer = getFooter(el);
      await footer.updateComplete;

      const input = getInput(el);
      input.textContent = 'Via keyboard';

      const received = new Promise<ChatMessage>((resolve) => {
        el.addEventListener(
          'yalo-chat-send-text-message',
          (e) => resolve((e as CustomEvent<ChatMessage>).detail),
          { once: true }
        );
      });

      input.dispatchEvent(
        new KeyboardEvent('keydown', {
          key: 'Enter',
          bubbles: true,
          composed: true,
        })
      );

      expect((await received).content).toBe('Via keyboard');
    });

    it('does not emit on Shift+Enter', async () => {
      const footer = getFooter(el);
      await footer.updateComplete;

      let emitted = false;
      el.addEventListener('yalo-chat-send-text-message', () => {
        emitted = true;
      });

      const input = getInput(el);
      input.textContent = 'Draft';
      input.dispatchEvent(
        new KeyboardEvent('keydown', {
          key: 'Enter',
          shiftKey: true,
          bubbles: true,
          composed: true,
        })
      );

      expect(emitted).toBe(false);
    });

    it('does not add the message when local insert fails', async () => {
      const errorSpy = vi.spyOn(el.logger, 'error');
      vi.spyOn(el.chatMessageRepository, 'insertChatMessage').mockResolvedValue(
        new Err(new Error('db full'))
      );
      const remoteSpy = vi.spyOn(el.yaloMessageRepository, 'insertMessage');

      dispatchFromFooter(
        el,
        'yalo-chat-send-text-message',
        ChatMessage.text({
          role: 'USER',
          timestamp: new Date(),
          content: 'will not persist',
        })
      );

      await vi.waitUntil(() =>
        errorSpy.mock.calls.some(
          (c) => c[0] === 'Unable to insert message locally'
        )
      );
      expect(remoteSpy).not.toHaveBeenCalled();
      expect(getMessageList(el).chatMessages).toHaveLength(0);
    });
  });

  describe('host-triggered text messages', () => {
    it('renders a user bubble and delivers the text through the window API', async () => {
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Ok(
          ChatMessage.text({
            role: 'USER',
            timestamp: new Date(),
            content: 'programmatic',
          })
        )
      );

      el.sendTextMessage('programmatic');

      await vi.waitUntil(() => getMessageList(el).chatMessages.length > 0);
      expect(getMessageList(el).chatMessages[0]).toMatchObject({
        role: 'USER',
        type: 'text',
        content: 'programmatic',
      });
    });

    it('ignores whitespace-only text on the window API', async () => {
      const insert = vi.spyOn(el.yaloMessageRepository, 'insertMessage');

      el.sendTextMessage('   ');

      await new Promise((resolve) => setTimeout(resolve, 30));
      expect(insert).not.toHaveBeenCalled();
      expect(getMessageList(el).chatMessages).toHaveLength(0);
    });

    it('buffers a text message sent before the window is ready and delivers it once ready', async () => {
      const insertMessage = vi
        .spyOn(YaloMessageRepositoryRemote.prototype, 'insertMessage')
        .mockImplementation((message: ChatMessage) =>
          Promise.resolve(new Ok(message))
        );

      const fresh = document.createElement(
        'yalo-chat-window'
      ) as YaloChatWindow;
      fresh.config = baseConfig;
      document.body.appendChild(fresh);
      // Send immediately, before hostConnected finishes wiring the repositories.
      fresh.sendTextMessage('buffered hello');

      await vi.waitUntil(() =>
        insertMessage.mock.calls.some((c) => c[0].content === 'buffered hello')
      );
      const delivered = insertMessage.mock.calls.find(
        (c) => c[0].content === 'buffered hello'
      );
      expect(delivered?.[0]).toMatchObject({
        role: 'USER',
        type: 'text',
        content: 'buffered hello',
      });

      // This spy is on the shared prototype, so restore it here to avoid
      // leaking into other tests in this file (its afterEach does not restore
      // mocks, since every other test spies on instances that are discarded).
      fresh.remove();
      insertMessage.mockRestore();
    });
  });

  describe('error display', () => {
    it('marks message as ERROR when remote insert fails', async () => {
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Err(new Error('network down'))
      );

      const footer = getFooter(el);
      await footer.updateComplete;

      typeInto(getInput(el), 'Will fail');
      await footer.updateComplete;

      getSendButton(el).click();

      await vi.waitUntil(() => {
        const messages = el.shadowRoot?.querySelector(
          'yalo-chat-message-list'
        ) as unknown as {
          chatMessages: ChatMessage[];
        };
        return messages?.chatMessages?.[0]?.status === 'ERROR';
      });

      const list = el.shadowRoot?.querySelector(
        'yalo-chat-message-list'
      ) as unknown as { chatMessages: ChatMessage[] };

      expect(list.chatMessages[0]).toMatchObject({
        content: 'Will fail',
        status: 'ERROR',
      });

      const persisted = await el.chatMessageRepository.getChatMessagePageDesc(
        null,
        10
      );
      expect(persisted.ok && persisted.value.data[0]).toMatchObject({
        content: 'Will fail',
        status: 'ERROR',
      });
    });

    const findById = (
      list: { chatMessages: ChatMessage[] },
      id: number | undefined
    ): ChatMessage | undefined => list.chatMessages.find((m) => m.id === id);

    it('retries an errored message and clears the error on success', async () => {
      const insertSpy = vi
        .spyOn(el.yaloMessageRepository, 'insertMessage')
        .mockResolvedValueOnce(new Err(new Error('network down')));

      const footer = getFooter(el);
      await footer.updateComplete;

      typeInto(getInput(el), 'Retry me');
      await footer.updateComplete;
      getSendButton(el).click();

      const list = el.shadowRoot?.querySelector(
        'yalo-chat-message-list'
      ) as unknown as { chatMessages: ChatMessage[] };

      await vi.waitUntil(() =>
        list.chatMessages.some(
          (m) => m.content === 'Retry me' && m.status === 'ERROR'
        )
      );
      const errored = list.chatMessages.find(
        (m) => m.content === 'Retry me' && m.status === 'ERROR'
      ) as ChatMessage;
      const erroredId = errored.id;

      insertSpy.mockResolvedValueOnce(new Ok(errored));

      el.shadowRoot?.querySelector('yalo-chat-message-list')?.dispatchEvent(
        new CustomEvent('yalo-chat-retry-message', {
          detail: errored,
          bubbles: true,
          composed: true,
        })
      );

      await vi.waitUntil(
        () => findById(list, erroredId)?.status === 'IN_PROGRESS'
      );

      expect(insertSpy).toHaveBeenCalledTimes(2);
      expect(findById(list, erroredId)).toMatchObject({
        id: erroredId,
        content: 'Retry me',
        status: 'IN_PROGRESS',
      });

      const persisted = await el.chatMessageRepository.getChatMessagePageDesc(
        null,
        100
      );
      const persistedMessage =
        persisted.ok && persisted.value.data.find((m) => m.id === erroredId);
      expect(persistedMessage).toMatchObject({
        id: erroredId,
        content: 'Retry me',
        status: 'IN_PROGRESS',
      });
    });

    it('ignores a retry event when the message has no id', async () => {
      const insertSpy = vi.spyOn(el.yaloMessageRepository, 'insertMessage');
      const replaceSpy = vi.spyOn(
        el.chatMessageRepository,
        'replaceChatMessage'
      );

      dispatchFromList(
        el,
        'yalo-chat-retry-message',
        ChatMessage.text({
          role: 'USER',
          timestamp: new Date(),
          content: 'no id',
        })
      );

      await new Promise((resolve) => setTimeout(resolve, 30));
      expect(insertSpy).not.toHaveBeenCalled();
      expect(replaceSpy).not.toHaveBeenCalled();
    });

    it('does not retry remotely when replacing locally for retry fails', async () => {
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Err(new Error('network down'))
      );

      const footer = getFooter(el);
      await footer.updateComplete;
      typeInto(getInput(el), 'fails to retry');
      await footer.updateComplete;
      getSendButton(el).click();

      await vi.waitUntil(
        () => getMessageList(el).chatMessages[0]?.status === 'ERROR'
      );
      const errored = getMessageList(el).chatMessages[0];

      const errorSpy = vi.spyOn(el.logger, 'error');
      vi.spyOn(
        el.chatMessageRepository,
        'replaceChatMessage'
      ).mockResolvedValue(new Err(new Error('replace fail')));
      const insertSpy = vi
        .spyOn(el.yaloMessageRepository, 'insertMessage')
        .mockClear();

      dispatchFromList(el, 'yalo-chat-retry-message', errored);

      await vi.waitUntil(() =>
        errorSpy.mock.calls.some(
          (c) => c[0] === 'Unable to update message for retry'
        )
      );
      expect(insertSpy).not.toHaveBeenCalled();
    });

    it('logs an error when persisting the ERROR status fails', async () => {
      const errorSpy = vi.spyOn(el.logger, 'error');
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Err(new Error('network down'))
      );
      vi.spyOn(
        el.chatMessageRepository,
        'replaceChatMessage'
      ).mockResolvedValue(new Err(new Error('replace fail')));

      const footer = getFooter(el);
      await footer.updateComplete;
      typeInto(getInput(el), 'cannot mark errored');
      await footer.updateComplete;
      getSendButton(el).click();

      await vi.waitUntil(() =>
        errorSpy.mock.calls.some(
          (c) => c[0] === 'Unable to persist message status locally'
        )
      );
      expect(getMessageList(el).chatMessages[0]).toMatchObject({
        content: 'cannot mark errored',
        status: 'IN_PROGRESS',
      });
    });

    it('keeps the message in ERROR when retry fails again', async () => {
      const insertSpy = vi
        .spyOn(el.yaloMessageRepository, 'insertMessage')
        .mockResolvedValue(new Err(new Error('still down')));

      const footer = getFooter(el);
      await footer.updateComplete;

      typeInto(getInput(el), 'Stays errored');
      await footer.updateComplete;
      getSendButton(el).click();

      const list = el.shadowRoot?.querySelector(
        'yalo-chat-message-list'
      ) as unknown as { chatMessages: ChatMessage[] };

      await vi.waitUntil(() =>
        list.chatMessages.some(
          (m) => m.content === 'Stays errored' && m.status === 'ERROR'
        )
      );
      const errored = list.chatMessages.find(
        (m) => m.content === 'Stays errored' && m.status === 'ERROR'
      ) as ChatMessage;
      const erroredId = errored.id;

      el.shadowRoot?.querySelector('yalo-chat-message-list')?.dispatchEvent(
        new CustomEvent('yalo-chat-retry-message', {
          detail: errored,
          bubbles: true,
          composed: true,
        })
      );

      await vi.waitUntil(() => insertSpy.mock.calls.length >= 2);
      await vi.waitUntil(() => findById(list, erroredId)?.status === 'ERROR');

      expect(findById(list, erroredId)).toMatchObject({
        id: erroredId,
        status: 'ERROR',
      });
    });
  });

  describe('sizing', () => {
    it('respects --yalo-chat-width and --yalo-chat-height overrides', async () => {
      el.open = true;
      el.style.setProperty('--yalo-chat-width', '320px');
      el.style.setProperty('--yalo-chat-height', '600px');
      await el.updateComplete;

      expect(getComputedStyle(el)).toMatchObject({
        width: '320px',
        height: '600px',
      });
    });
  });

  describe('chat-footer expansion', () => {
    it('shows a scrollbar when content exceeds the max height', async () => {
      el.open = true;
      await el.updateComplete;

      const footer = getFooter(el);
      await footer.updateComplete;

      const input = getInput(el);
      typeInto(input, 'Line 1\nLine 2\nLine 3\nLine 4\nLine 5\nLine 6');

      expect(input.scrollHeight).toBeGreaterThan(input.clientHeight);
    });

    it('grows the input height when long text is entered', async () => {
      el.open = true;
      await el.updateComplete;

      const footer = getFooter(el);
      await footer.updateComplete;

      const input = getInput(el);
      const initialHeight = input.scrollHeight;

      typeInto(input, 'Line 1\nLine 2\nLine 3');

      expect(input.scrollHeight).toBeGreaterThan(initialHeight);
    });

    it('shrinks back to a single line after sending', async () => {
      el.open = true;
      await el.updateComplete;

      const footer = getFooter(el);
      await footer.updateComplete;

      const input = getInput(el);
      const initialHeight = input.scrollHeight;
      typeInto(input, 'Line 1\nLine 2\nLine 3');
      const expandedHeight = input.scrollHeight;
      expect(expandedHeight).toBeGreaterThan(initialHeight);

      getSendButton(el).click();
      await footer.updateComplete;

      expect(input).toMatchObject({
        textContent: '',
        scrollHeight: initialHeight,
      });
    });
  });

  describe('sending voice messages', () => {
    const buildVoiceMessage = (): ChatMessage =>
      ChatMessage.voice({
        role: 'USER',
        timestamp: new Date(),
        fileName: 'voice-1.webm',
        amplitudes: [1, 2, 3],
        duration: 1,
        blob: new Blob(['audio'], { type: 'audio/webm' }),
        mediaType: 'audio/webm',
      });

    it('persists the voice message locally and keeps it in progress on success', async () => {
      const voice = buildVoiceMessage();
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Ok(voice)
      );

      dispatchFromFooter(el, 'yalo-chat-send-voice-message', {
        message: voice,
        blob: voice.blob,
      });

      await vi.waitUntil(() => getMessageList(el).chatMessages.length > 0);
      expect(getMessageList(el).chatMessages[0]).toMatchObject({
        type: 'voice',
        fileName: 'voice-1.webm',
        status: 'IN_PROGRESS',
      });
    });

    it('marks the voice message as ERROR when remote insert fails', async () => {
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Err(new Error('upload failed'))
      );
      const voice = buildVoiceMessage();

      dispatchFromFooter(el, 'yalo-chat-send-voice-message', {
        message: voice,
        blob: voice.blob,
      });

      await vi.waitUntil(
        () => getMessageList(el).chatMessages[0]?.status === 'ERROR'
      );
      expect(getMessageList(el).chatMessages[0]).toMatchObject({
        type: 'voice',
        status: 'ERROR',
      });
    });

    it('flips isWriting to true after a successful send', async () => {
      const voice = buildVoiceMessage();
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Ok(voice)
      );

      dispatchFromFooter(el, 'yalo-chat-send-voice-message', {
        message: voice,
        blob: voice.blob,
      });

      await vi.waitUntil(() => getMessageList(el).isWriting === true);
    });

    it('does not add the voice message when local insert fails', async () => {
      const errorSpy = vi.spyOn(el.logger, 'error');
      vi.spyOn(el.chatMessageRepository, 'insertChatMessage').mockResolvedValue(
        new Err(new Error('db full'))
      );
      const remoteSpy = vi.spyOn(el.yaloMessageRepository, 'insertMessage');
      const voice = buildVoiceMessage();

      dispatchFromFooter(el, 'yalo-chat-send-voice-message', {
        message: voice,
        blob: voice.blob,
      });

      await vi.waitUntil(() =>
        errorSpy.mock.calls.some(
          (c) => c[0] === 'Unable to insert voice message locally'
        )
      );
      expect(remoteSpy).not.toHaveBeenCalled();
      expect(getMessageList(el).chatMessages).toHaveLength(0);
    });
  });

  describe('sending image messages', () => {
    const buildImageMessage = (): ChatMessage =>
      ChatMessage.image({
        role: 'USER',
        timestamp: new Date(),
        fileName: 'photo.png',
        mediaType: 'image/png',
        blob: new Blob(['img'], { type: 'image/png' }),
      });

    it('persists an image message and keeps it in progress on success', async () => {
      const image = buildImageMessage();
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Ok(image)
      );

      dispatchFromFooter(el, 'yalo-chat-send-image-message', {
        message: image,
        file: new File([image.blob!], image.fileName!, {
          type: image.mediaType,
        }),
      });

      await vi.waitUntil(() => getMessageList(el).chatMessages.length > 0);
      expect(getMessageList(el).chatMessages[0]).toMatchObject({
        type: 'image',
        fileName: 'photo.png',
        status: 'IN_PROGRESS',
      });
    });

    it('marks an image message as ERROR when remote insert fails', async () => {
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Err(new Error('upload failed'))
      );
      const image = buildImageMessage();

      dispatchFromFooter(el, 'yalo-chat-send-image-message', {
        message: image,
        file: new File([image.blob!], image.fileName!, {
          type: image.mediaType,
        }),
      });

      await vi.waitUntil(
        () => getMessageList(el).chatMessages[0]?.status === 'ERROR'
      );
      expect(getMessageList(el).chatMessages[0]).toMatchObject({
        type: 'image',
        status: 'ERROR',
      });
    });

    it('does not add the image message when local insert fails', async () => {
      const errorSpy = vi.spyOn(el.logger, 'error');
      vi.spyOn(el.chatMessageRepository, 'insertChatMessage').mockResolvedValue(
        new Err(new Error('db full'))
      );
      const remoteSpy = vi.spyOn(el.yaloMessageRepository, 'insertMessage');
      const image = buildImageMessage();

      dispatchFromFooter(el, 'yalo-chat-send-image-message', {
        message: image,
        file: new File([image.blob!], image.fileName!, {
          type: image.mediaType,
        }),
      });

      await vi.waitUntil(() =>
        errorSpy.mock.calls.some(
          (c) => c[0] === 'Unable to insert image message locally'
        )
      );
      expect(remoteSpy).not.toHaveBeenCalled();
      expect(getMessageList(el).chatMessages).toHaveLength(0);
    });
  });

  describe('sending attachment messages', () => {
    const buildAttachmentMessage = (): ChatMessage =>
      ChatMessage.attachment({
        role: 'USER',
        timestamp: new Date(),
        fileName: 'doc.pdf',
        mediaType: 'application/pdf',
        blob: new Blob(['pdf'], { type: 'application/pdf' }),
      });

    it('persists an attachment message and keeps it in progress on success', async () => {
      const attachment = buildAttachmentMessage();
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Ok(attachment)
      );

      dispatchFromFooter(el, 'yalo-chat-send-attachment-message', {
        message: attachment,
        file: new File([attachment.blob!], attachment.fileName!, {
          type: attachment.mediaType,
        }),
      });

      await vi.waitUntil(() => getMessageList(el).chatMessages.length > 0);
      expect(getMessageList(el).chatMessages[0]).toMatchObject({
        type: 'attachment',
        fileName: 'doc.pdf',
        status: 'IN_PROGRESS',
      });
    });

    it('marks an attachment message as ERROR when remote insert fails', async () => {
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Err(new Error('upload failed'))
      );
      const attachment = buildAttachmentMessage();

      dispatchFromFooter(el, 'yalo-chat-send-attachment-message', {
        message: attachment,
        file: new File([attachment.blob!], attachment.fileName!, {
          type: attachment.mediaType,
        }),
      });

      await vi.waitUntil(
        () => getMessageList(el).chatMessages[0]?.status === 'ERROR'
      );
      expect(getMessageList(el).chatMessages[0]).toMatchObject({
        type: 'attachment',
        status: 'ERROR',
      });
    });

    it('does not add the attachment message when local insert fails', async () => {
      const errorSpy = vi.spyOn(el.logger, 'error');
      vi.spyOn(el.chatMessageRepository, 'insertChatMessage').mockResolvedValue(
        new Err(new Error('db full'))
      );
      const remoteSpy = vi.spyOn(el.yaloMessageRepository, 'insertMessage');
      const attachment = buildAttachmentMessage();

      dispatchFromFooter(el, 'yalo-chat-send-attachment-message', {
        message: attachment,
        file: new File([attachment.blob!], attachment.fileName!, {
          type: attachment.mediaType,
        }),
      });

      await vi.waitUntil(() =>
        errorSpy.mock.calls.some(
          (c) => c[0] === 'Unable to insert attachment message locally'
        )
      );
      expect(remoteSpy).not.toHaveBeenCalled();
      expect(getMessageList(el).chatMessages).toHaveLength(0);
    });
  });

  describe('product quantity updates', () => {
    const seedProductMessage = async (
      product: Product
    ): Promise<{ id: number }> => {
      const message = ChatMessage.product({
        role: 'AGENT',
        timestamp: new Date(),
        products: [product],
      });
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Ok(message)
      );
      dispatchFromFooter(el, 'yalo-chat-send-text-message', message);
      await vi.waitUntil(
        () =>
          getMessageList(el).chatMessages[0]?.products?.[0]?.sku === product.sku
      );
      const id = getMessageList(el).chatMessages[0].id;
      if (id === undefined) {
        throw new Error('expected seeded message to have an id');
      }
      return { id };
    };

    it('increments unitsAdded and persists the updated message', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-1',
          name: 'Soda',
          price: 1,
          unitName: 'unit',
        })
      );
      const updateCart = vi.spyOn(
        el.yaloMessageRepository,
        'updateCartProduct'
      );

      dispatchFromList(el, 'yalo-chat-product-quantity-change', {
        messageId: seeded.id,
        sku: 'sku-1',
        unitType: 'unit',
        value: 3,
      });

      await vi.waitUntil(
        () => getMessageList(el).chatMessages[0].products[0].unitsAdded === 3
      );
      expect(updateCart).not.toHaveBeenCalled();
      expect(getMessageList(el).chatMessages[0].products[0]).toMatchObject({
        sku: 'sku-1',
        unitsAdded: 3,
      });
    });

    it('rolls over subunits into whole units when value exceeds subunits per unit', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-4',
          name: 'Pack',
          price: 4,
          unitName: 'pack',
          subunitName: 'piece',
          subunits: 6,
        })
      );

      dispatchFromList(el, 'yalo-chat-product-quantity-change', {
        messageId: seeded.id,
        sku: 'sku-4',
        unitType: 'subunit',
        value: 14,
      });

      await vi.waitUntil(
        () => getMessageList(el).chatMessages[0].products[0].unitsAdded === 2
      );
      expect(getMessageList(el).chatMessages[0].products[0]).toMatchObject({
        unitsAdded: 2,
        subunitsAdded: 2,
      });
    });

    it('clamps negative inputs to zero', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-5',
          name: 'Thing',
          price: 5,
          unitName: 'unit',
          unitsAdded: 2,
        })
      );

      dispatchFromList(el, 'yalo-chat-product-quantity-change', {
        messageId: seeded.id,
        sku: 'sku-5',
        unitType: 'unit',
        value: -7,
      });

      await vi.waitUntil(
        () => getMessageList(el).chatMessages[0].products[0].unitsAdded === 0
      );
    });

    it('is a no-op when the message id is unknown', async () => {
      await seedProductMessage(
        new Product({
          sku: 'sku-6',
          name: 'Other',
          price: 6,
          unitName: 'unit',
        })
      );
      const updateCart = vi.spyOn(
        el.yaloMessageRepository,
        'updateCartProduct'
      );

      dispatchFromList(el, 'yalo-chat-product-quantity-change', {
        messageId: 99999,
        sku: 'sku-6',
        unitType: 'unit',
        value: 1,
      });

      await new Promise((resolve) => setTimeout(resolve, 30));
      expect(updateCart).not.toHaveBeenCalled();
      expect(getMessageList(el).chatMessages[0].products[0]).toMatchObject({
        unitsAdded: 0,
      });
    });

    it('logs an error and keeps the original quantity when replacing the message fails', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-7',
          name: 'Item',
          price: 7,
          unitName: 'unit',
        })
      );
      const errorSpy = vi.spyOn(el.logger, 'error');
      vi.spyOn(
        el.chatMessageRepository,
        'replaceChatMessage'
      ).mockResolvedValue(new Err(new Error('replace fail')));

      dispatchFromList(el, 'yalo-chat-product-quantity-change', {
        messageId: seeded.id,
        sku: 'sku-7',
        unitType: 'unit',
        value: 4,
      });

      await vi.waitUntil(() =>
        errorSpy.mock.calls.some(
          (c) => c[0] === 'Unable to update product quantity'
        )
      );
      expect(getMessageList(el).chatMessages[0].products[0]).toMatchObject({
        unitsAdded: 0,
      });
    });
  });

  describe('product add-to-cart confirmation', () => {
    const seedProductMessage = async (
      product: Product
    ): Promise<{ id: number }> => {
      const message = ChatMessage.product({
        role: 'AGENT',
        timestamp: new Date(),
        products: [product],
      });
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Ok(message)
      );
      dispatchFromFooter(el, 'yalo-chat-send-text-message', message);
      await vi.waitUntil(
        () =>
          getMessageList(el).chatMessages[0]?.products?.[0]?.sku === product.sku
      );
      const id = getMessageList(el).chatMessages[0].id;
      if (id === undefined) {
        throw new Error('expected seeded message to have an id');
      }
      return { id };
    };

    it('persists inCart=true on the product and sends updateCartProduct', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-cart',
          name: 'Soda',
          price: 1,
          unitName: 'unit',
          unitsAdded: 2,
        })
      );
      const updateCart = vi
        .spyOn(el.yaloMessageRepository, 'updateCartProduct')
        .mockResolvedValue(new Ok(undefined));

      dispatchFromList(el, 'yalo-chat-product-add-to-cart', {
        messageId: seeded.id,
        sku: 'sku-cart',
      });

      await vi.waitUntil(
        () => getMessageList(el).chatMessages[0].products[0].inCart === true
      );
      expect(updateCart).toHaveBeenCalledWith('sku-cart', 2, undefined);
      expect(getMessageList(el).chatMessages[0].products[0]).toMatchObject({
        sku: 'sku-cart',
        inCart: true,
      });
    });

    it('does not mark the product as in cart when sending updateCartProduct fails', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-fail',
          name: 'Item',
          price: 1,
          unitName: 'unit',
          unitsAdded: 2,
        })
      );
      const errorSpy = vi.spyOn(el.logger, 'error');
      vi.spyOn(el.yaloMessageRepository, 'updateCartProduct').mockResolvedValue(
        new Err(new Error('send fail'))
      );

      dispatchFromList(el, 'yalo-chat-product-add-to-cart', {
        messageId: seeded.id,
        sku: 'sku-fail',
      });

      await vi.waitUntil(() =>
        errorSpy.mock.calls.some(
          (c) => c[0] === 'Unable to send updateCartProduct'
        )
      );
      expect(getMessageList(el).chatMessages[0].products[0]).toMatchObject({
        sku: 'sku-fail',
        inCart: false,
      });
    });

    it('waits for an async updateCartProduct command before marking the product as in cart', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-async',
          name: 'Item',
          price: 1,
          unitName: 'unit',
          unitsAdded: 1,
        })
      );
      let resolveCommand!: () => void;
      const callback = vi.fn().mockReturnValue(
        new Promise<void>((resolve) => {
          resolveCommand = resolve;
        })
      );
      el.commands.set('updateCartProduct', callback);

      dispatchFromList(el, 'yalo-chat-product-add-to-cart', {
        messageId: seeded.id,
        sku: 'sku-async',
      });

      await vi.waitUntil(() => callback.mock.calls.length > 0);
      expect(getMessageList(el).chatMessages[0].products[0]).toMatchObject({
        inCart: false,
      });

      resolveCommand();
      await vi.waitUntil(
        () => getMessageList(el).chatMessages[0].products[0].inCart === true
      );
    });

    it('does not mark the product as in cart when the updateCartProduct command throws', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-throw',
          name: 'Item',
          price: 1,
          unitName: 'unit',
          unitsAdded: 1,
        })
      );
      const errorSpy = vi.spyOn(el.logger, 'error');
      el.commands.set('updateCartProduct', () => {
        throw new Error('command fail');
      });

      dispatchFromList(el, 'yalo-chat-product-add-to-cart', {
        messageId: seeded.id,
        sku: 'sku-throw',
      });

      await vi.waitUntil(() =>
        errorSpy.mock.calls.some(
          (c) => c[0] === 'updateCartProduct command failed'
        )
      );
      expect(getMessageList(el).chatMessages[0].products[0]).toMatchObject({
        sku: 'sku-throw',
        inCart: false,
      });
    });

    it('forwards subunitsAdded when greater than zero', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-sub',
          name: 'Six-pack',
          price: 5,
          unitName: 'unit',
          subunitName: 'bottle',
          subunits: 6,
          unitsAdded: 1,
          subunitsAdded: 4,
        })
      );
      const updateCart = vi
        .spyOn(el.yaloMessageRepository, 'updateCartProduct')
        .mockResolvedValue(new Ok(undefined));

      dispatchFromList(el, 'yalo-chat-product-add-to-cart', {
        messageId: seeded.id,
        sku: 'sku-sub',
      });

      await vi.waitUntil(() => updateCart.mock.calls.length > 0);
      expect(updateCart).toHaveBeenCalledWith('sku-sub', 1, 4);
    });

    it('sends updateCartProduct with the latest quantities when the product is already in the cart', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-update',
          name: 'Item',
          price: 1,
          unitName: 'unit',
          unitsAdded: 5,
          inCart: true,
        })
      );
      const updateCart = vi
        .spyOn(el.yaloMessageRepository, 'updateCartProduct')
        .mockResolvedValue(new Ok(undefined));

      dispatchFromList(el, 'yalo-chat-product-add-to-cart', {
        messageId: seeded.id,
        sku: 'sku-update',
      });

      await vi.waitUntil(() => updateCart.mock.calls.length > 0);
      expect(updateCart).toHaveBeenCalledWith('sku-update', 5, undefined);
    });

    it('routes updateCartProduct through a registered command when present', async () => {
      const seeded = await seedProductMessage(
        new Product({
          sku: 'sku-cmd',
          name: 'Item',
          price: 1,
          unitName: 'unit',
          unitsAdded: 3,
        })
      );
      const callback = vi.fn();
      el.commands.set('updateCartProduct', callback);
      const updateCart = vi.spyOn(
        el.yaloMessageRepository,
        'updateCartProduct'
      );

      dispatchFromList(el, 'yalo-chat-product-add-to-cart', {
        messageId: seeded.id,
        sku: 'sku-cmd',
      });

      await vi.waitUntil(() => callback.mock.calls.length > 0);
      expect(callback).toHaveBeenCalledWith({
        sku: 'sku-cmd',
        units: 3,
        subunits: undefined,
      });
      expect(updateCart).not.toHaveBeenCalled();
    });
  });

  describe('go to cart command', () => {
    it('runs the registered goToCart command with no payload', async () => {
      const callback = vi.fn();
      el.commands.set('goToCart', callback);

      dispatchFromList(el, 'yalo-chat-go-to-cart');

      await vi.waitUntil(() => callback.mock.calls.length > 0);
      expect(callback).toHaveBeenCalledWith(undefined);
    });

    it('logs a warning when no goToCart command is registered', async () => {
      const warnSpy = vi.spyOn(el.logger, 'warn').mockReturnValue();

      dispatchFromList(el, 'yalo-chat-go-to-cart');

      await vi.waitUntil(() => warnSpy.mock.calls.length > 0);
      expect(warnSpy).toHaveBeenCalledWith('No goToCart command registered');
    });

    it('runs the registered goToCart command from the confirmation footer', async () => {
      const message = ChatMessage.productConfirmation({
        role: 'AGENT',
        timestamp: new Date(),
        header: 'Added to cart',
        content: 'You have 3 bags',
        footer: 'Continue shopping',
        button: { text: 'Done', type: 'reply' },
        product: new Product({
          sku: 'sku-1',
          name: 'Bag',
          price: 1,
          unitName: 'unit',
          unitsAdded: 3,
        }),
      });
      vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
        new Ok(message)
      );
      vi.spyOn(el.yaloMessageRepository, 'updateCartProduct').mockResolvedValue(
        new Ok(undefined)
      );
      dispatchFromFooter(el, 'yalo-chat-send-text-message', message);
      await vi.waitUntil(() => getMessageList(el).chatMessages.length > 0);

      const callback = vi.fn();
      el.commands = new Map([['goToCart', callback]]);
      await el.updateComplete;

      const listEl = el.shadowRoot!.querySelector(
        'yalo-chat-message-list'
      ) as LitElement;
      await listEl.updateComplete;
      const assistant = listEl.shadowRoot!.querySelector(
        'yalo-chat-assistant-message'
      ) as LitElement;
      await assistant.updateComplete;
      const card = assistant.shadowRoot!.querySelector(
        'yalo-chat-product-confirmation-message'
      ) as LitElement;
      await card.updateComplete;

      const button =
        card.shadowRoot!.querySelector<HTMLButtonElement>('.button')!;
      expect(button.textContent).toContain('Done');
      expect(card.shadowRoot!.querySelector('.footer')).toBeNull();

      button.click();
      await vi.waitUntil(() => card.shadowRoot!.querySelector('.footer'));

      card.shadowRoot!.querySelector<HTMLButtonElement>('.footer')!.click();
      await vi.waitUntil(() => callback.mock.calls.length > 0);
      expect(callback).toHaveBeenCalledWith(undefined);
    });
  });
});

describe('YaloChatWindow ephemeral session mode', () => {
  let deleteSpy: ReturnType<typeof vi.spyOn>;

  beforeEach(() => {
    deleteSpy = vi.spyOn(indexedDB, 'deleteDatabase');
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('never deletes the shared database, even in ephemeral mode', async () => {
    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = { ...baseConfig, sessionMode: 'ephemeral' };
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);
    window.dispatchEvent(new PageTransitionEvent('pagehide'));

    expect(deleteSpy).not.toHaveBeenCalled();
  });

  it('starts with an empty conversation in ephemeral mode even if the database has prior messages', async () => {
    const seeded = document.createElement('yalo-chat-window') as YaloChatWindow;
    seeded.config = baseConfig;
    document.body.appendChild(seeded);
    await vi.waitUntil(() => seeded.yaloMessageRepository !== undefined);
    await seeded.chatMessageRepository.insertChatMessage(
      ChatMessage.text({
        role: 'AGENT',
        timestamp: new Date('2026-01-01T00:00:00Z'),
        content: 'older',
      })
    );
    seeded.remove();

    const fresh = document.createElement('yalo-chat-window') as YaloChatWindow;
    fresh.config = { ...baseConfig, sessionMode: 'ephemeral' };
    document.body.appendChild(fresh);
    await vi.waitUntil(() => fresh.yaloMessageRepository !== undefined);

    expect(getMessageList(fresh).chatMessages).toHaveLength(0);
  });

  it('clears the ephemeral session when the window is removed without a pagehide', async () => {
    const clearToken = vi.spyOn(TokenRepositoryLocal.prototype, 'clearSession');
    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = { ...baseConfig, sessionMode: 'ephemeral' };
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);
    await el.chatMessageRepository.insertChatMessage(
      ChatMessage.text({
        role: 'AGENT',
        timestamp: new Date('2026-01-01T00:00:00Z'),
        content: 'ephemeral',
      })
    );

    el.remove();

    await vi.waitUntil(() => clearToken.mock.calls.length > 0);
    expect(await countStoredMessages()).toBe(0);
  });

  it('keeps the session when a window of any other mode is removed', async () => {
    const clearToken = vi.spyOn(TokenRepositoryLocal.prototype, 'clearSession');
    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = baseConfig;
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);
    await el.chatMessageRepository.insertChatMessage(
      ChatMessage.text({
        role: 'AGENT',
        timestamp: new Date('2026-01-01T00:00:00Z'),
        content: 'persistent',
      })
    );

    el.remove();

    expect(clearToken).not.toHaveBeenCalled();
    expect(await countStoredMessages()).toBe(1);
  });

  it('reclaims ephemeral sessions no document holds any more', async () => {
    await seedEphemeralSession('abandoned-session');

    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = { ...baseConfig, sessionMode: 'ephemeral' };
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);

    expect(await readStoredTokenKeys()).not.toContain(
      'token:abandoned-session'
    );
    expect(await countStoredMessages()).toBe(0);
  });

  it('keeps ephemeral sessions another document is still holding', async () => {
    await seedEphemeralSession('live-session');
    const release = await holdEphemeralLock('live-session');

    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = { ...baseConfig, sessionMode: 'ephemeral' };
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);

    expect(await readStoredTokenKeys()).toContain('token:live-session');
    expect(await countStoredMessages()).toBe(1);
    release();
  });

  it('reclaims legacy ephemeral sessions even when the mode is no longer ephemeral', async () => {
    const legacyId = `org-1-channel-1-anonymous-${crypto.randomUUID()}`;
    await seedEphemeralSession(legacyId, { legacy: true });

    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = baseConfig;
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);

    expect(await readStoredTokenKeys()).not.toContain(`token:${legacyId}`);
    expect(await countStoredMessages()).toBe(0);
  });

  it('keeps legacy sessions that were never ephemeral', async () => {
    await seedEphemeralSession('org-2-channel-9-anonymous', { legacy: true });

    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = baseConfig;
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);

    expect(await readStoredTokenKeys()).toContain(
      'token:org-2-channel-9-anonymous'
    );
    expect(await countStoredMessages()).toBe(1);
  });

  it('keeps messages from other sessions intact when this session is ephemeral', async () => {
    const otherConfig = { ...baseConfig, channelId: 'other-channel' };

    const other = document.createElement('yalo-chat-window') as YaloChatWindow;
    other.config = otherConfig;
    document.body.appendChild(other);
    await vi.waitUntil(() => other.yaloMessageRepository !== undefined);
    await other.chatMessageRepository.insertChatMessage(
      ChatMessage.text({
        role: 'AGENT',
        timestamp: new Date('2026-01-01T00:00:00Z'),
        content: 'theirs',
      })
    );
    other.remove();

    const mine = document.createElement('yalo-chat-window') as YaloChatWindow;
    mine.config = { ...baseConfig, sessionMode: 'ephemeral' };
    document.body.appendChild(mine);
    await vi.waitUntil(() => mine.yaloMessageRepository !== undefined);

    const reopened = document.createElement(
      'yalo-chat-window'
    ) as YaloChatWindow;
    reopened.config = otherConfig;
    document.body.appendChild(reopened);
    await vi.waitUntil(() => reopened.yaloMessageRepository !== undefined);

    expect(getMessageList(reopened).chatMessages).toHaveLength(1);
  });
});

describe('YaloChatWindow initial fetch failure', () => {
  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('logs an error and renders an empty list when the initial fetch fails', async () => {
    vi.spyOn(
      ChatMessageRepositoryLocal.prototype,
      'getChatMessagePageDesc'
    ).mockResolvedValue(new Err(new Error('db down')));

    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = baseConfig;
    const errorSpy = vi.spyOn(el.logger, 'error');
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);

    expect(errorSpy).toHaveBeenCalledWith('Unable to fetch messages');
    expect(getMessageList(el).chatMessages).toHaveLength(0);
  });
});

describe('YaloChatWindow incoming messages', () => {
  let el: YaloChatWindow;
  let subscribeCallback: PollCallback | undefined;
  let unsubscribeSpy: ReturnType<typeof vi.spyOn>;

  beforeEach(async () => {
    subscribeCallback = undefined;
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'subscribeToMessages'
    ).mockImplementation(function (
      this: YaloMessageRepositoryRemote,
      cb: PollCallback
    ) {
      subscribeCallback = cb;
    });
    unsubscribeSpy = vi
      .spyOn(YaloMessageRepositoryRemote.prototype, 'unsubscribeMessages')
      .mockReturnValue();
    el = await createElement();
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('prepends an incoming message to the list', async () => {
    expect(subscribeCallback).toBeDefined();
    const incoming = ChatMessage.text({
      role: 'AGENT',
      timestamp: new Date(),
      content: 'Hello from agent',
    });

    subscribeCallback!([incoming]);

    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0]?.content === 'Hello from agent'
    );
    expect(getMessageList(el).chatMessages[0]).toMatchObject({
      content: 'Hello from agent',
      role: 'AGENT',
    });
  });

  it('clears isWriting when incoming messages arrive', async () => {
    vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
      new Ok(
        ChatMessage.text({
          role: 'USER',
          timestamp: new Date(),
          content: 'hi',
        })
      )
    );
    dispatchFromFooter(
      el,
      'yalo-chat-send-text-message',
      ChatMessage.text({
        role: 'USER',
        timestamp: new Date(),
        content: 'hi',
      })
    );

    await vi.waitUntil(() => getMessageList(el).isWriting === true);

    subscribeCallback!([
      ChatMessage.text({
        role: 'AGENT',
        timestamp: new Date(),
        content: 'reply',
      }),
    ]);

    await vi.waitUntil(() => getMessageList(el).isWriting === false);
  });

  it('forwards a chat-status message to the header without adding it to the list', async () => {
    const status = ChatMessage.chatStatus({
      timestamp: new Date(),
      content: 'Agent is typing',
      wiId: 'status-1',
    });

    subscribeCallback!([status]);

    await vi.waitUntil(() => getHeader(el).statusMessage === 'Agent is typing');
    expect(getMessageList(el).chatMessages).toHaveLength(0);
  });

  it('clears the header status when an empty chat-status arrives', async () => {
    subscribeCallback!([
      ChatMessage.chatStatus({
        timestamp: new Date(),
        content: 'Agent is typing',
      }),
    ]);
    await vi.waitUntil(() => getHeader(el).statusMessage === 'Agent is typing');

    subscribeCallback!([
      ChatMessage.chatStatus({ timestamp: new Date(), content: '' }),
    ]);

    await vi.waitUntil(() => getHeader(el).statusMessage === '');
  });

  it('uses the last chat-status when multiple arrive in the same batch', async () => {
    subscribeCallback!([
      ChatMessage.chatStatus({ timestamp: new Date(), content: 'first' }),
      ChatMessage.chatStatus({ timestamp: new Date(), content: 'second' }),
    ]);

    await vi.waitUntil(() => getHeader(el).statusMessage === 'second');
  });

  it('still prepends regular messages when the batch also contains a chat-status', async () => {
    subscribeCallback!([
      ChatMessage.chatStatus({
        timestamp: new Date(),
        content: 'Agent is typing',
      }),
      ChatMessage.text({
        role: 'AGENT',
        timestamp: new Date(),
        content: 'And here is the reply',
      }),
    ]);

    await vi.waitUntil(
      () =>
        getMessageList(el).chatMessages[0]?.content === 'And here is the reply'
    );
    expect(getHeader(el).statusMessage).toBe('Agent is typing');
    expect(getMessageList(el).chatMessages).toHaveLength(1);
  });

  it('unsubscribes when the element is removed from the DOM', () => {
    unsubscribeSpy.mockClear();
    el.remove();
    expect(unsubscribeSpy).toHaveBeenCalled();
  });
});

describe('YaloChatWindow message ack', () => {
  let el: YaloChatWindow;
  let subscribeCallback: PollCallback | undefined;

  beforeEach(async () => {
    subscribeCallback = undefined;
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'subscribeToMessages'
    ).mockImplementation(function (
      this: YaloMessageRepositoryRemote,
      cb: PollCallback
    ) {
      subscribeCallback = cb;
    });
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'unsubscribeMessages'
    ).mockReturnValue();
    el = await createElement();
    vi.useFakeTimers();
  });

  afterEach(async () => {
    vi.useRealTimers();
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  const sendUserMessage = async (content: string): Promise<number> => {
    dispatchFromFooter(
      el,
      'yalo-chat-send-text-message',
      ChatMessage.text({
        role: 'USER',
        timestamp: new Date(),
        content,
      })
    );
    await vi.waitFor(() => {
      const id = getMessageList(el).chatMessages[0]?.id;
      if (id === undefined) {
        throw new Error('Message not inserted yet');
      }
      return id;
    });
    return getMessageList(el).chatMessages[0].id as number;
  };

  const ackFor = (correlationId: string): SdkMessageAck => ({
    type: SdkMessageAckType.SDK_MESSAGE_ACK_TYPE_MESSAGE_ACK,
    correlationId,
    timestamp: new Date('2026-01-01T00:00:00Z'),
  });

  it('marks the message as ERROR when no ack arrives within 10s', async () => {
    vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
      new Ok(
        ChatMessage.text({
          role: 'USER',
          timestamp: new Date(),
          content: 'no ack',
        })
      )
    );

    const id = await sendUserMessage('no ack');

    await vi.advanceTimersByTimeAsync(10000);
    await vi.waitFor(
      () =>
        getMessageList(el).chatMessages.find((m) => m.id === id)?.status ===
        'ERROR'
    );
  });

  it('does not mark the message as ERROR when the ack arrives in time', async () => {
    vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
      new Ok(
        ChatMessage.text({
          role: 'USER',
          timestamp: new Date(),
          content: 'on time',
        })
      )
    );

    const id = await sendUserMessage('on time');

    subscribeCallback!(ackFor(String(id)));

    await vi.advanceTimersByTimeAsync(15000);
    expect(
      getMessageList(el).chatMessages.find((m) => m.id === id)?.status
    ).not.toBe('ERROR');
  });

  it('reverts a message from ERROR to IN_PROGRESS when a late ack arrives', async () => {
    vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockResolvedValue(
      new Ok(
        ChatMessage.text({
          role: 'USER',
          timestamp: new Date(),
          content: 'late ack',
        })
      )
    );

    const id = await sendUserMessage('late ack');

    await vi.advanceTimersByTimeAsync(10000);
    await vi.waitFor(
      () =>
        getMessageList(el).chatMessages.find((m) => m.id === id)?.status ===
        'ERROR'
    );

    subscribeCallback!(ackFor(String(id)));

    await vi.waitFor(
      () =>
        getMessageList(el).chatMessages.find((m) => m.id === id)?.status ===
        'IN_PROGRESS'
    );
  });

  it('ignores acks whose correlation id has no matching local message', async () => {
    subscribeCallback!(ackFor('999999'));
    await vi.advanceTimersByTimeAsync(0);
    expect(getMessageList(el).chatMessages).toHaveLength(0);
  });
});

describe('YaloChatWindow custom commands', () => {
  let el: YaloChatWindow;
  let subscribeCallback: PollCallback | undefined;

  beforeEach(async () => {
    subscribeCallback = undefined;
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'subscribeToMessages'
    ).mockImplementation(function (
      this: YaloMessageRepositoryRemote,
      cb: PollCallback
    ) {
      subscribeCallback = cb;
    });
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'unsubscribeMessages'
    ).mockReturnValue();
    el = await createElement();
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  const customCommandMessage = (
    request = {},
    correlationId = 'corr-1'
  ): SdkMessage => ({
    correlationId,
    timestamp: new Date(),
    customCommandRequest: {
      commandId: 'refreshCatalog',
      payload: '{"region":"mx"}',
      timestamp: undefined,
      ...request,
    },
  });

  it('finds the handler by command id and sends a success response with its result', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendCustomCommandResponse')
      .mockResolvedValue(new Ok(undefined));
    const handler = vi.fn().mockResolvedValue('{"done":true}');
    el.commands = new Map([['refreshCatalog', handler]]);

    subscribeCallback!(customCommandMessage());

    await vi.waitUntil(() => sendSpy.mock.calls.length > 0);
    expect(handler).toHaveBeenCalledWith('{"region":"mx"}');
    expect(sendSpy).toHaveBeenCalledWith('corr-1', 'success', '{"done":true}');
  });

  it('sends an empty payload when the handler returns nothing', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendCustomCommandResponse')
      .mockResolvedValue(new Ok(undefined));
    el.commands = new Map([['refreshCatalog', vi.fn()]]);

    subscribeCallback!(customCommandMessage());

    await vi.waitUntil(() => sendSpy.mock.calls.length > 0);
    expect(sendSpy).toHaveBeenCalledWith('corr-1', 'success', '');
  });

  it('sends an error response when the handler throws', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendCustomCommandResponse')
      .mockResolvedValue(new Ok(undefined));
    const handler = vi.fn().mockRejectedValue(new Error('boom'));
    el.commands = new Map([['refreshCatalog', handler]]);

    subscribeCallback!(customCommandMessage());

    await vi.waitUntil(() => sendSpy.mock.calls.length > 0);
    expect(sendSpy).toHaveBeenCalledWith('corr-1', 'error', '');
  });

  it('logs a warning and sends no response when no handler is registered for the command id', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendCustomCommandResponse')
      .mockResolvedValue(new Ok(undefined));
    const warnSpy = vi.spyOn(el.logger, 'warn').mockReturnValue();

    subscribeCallback!(customCommandMessage({ commandId: 'unknown' }));

    await vi.waitUntil(() => warnSpy.mock.calls.length > 0);
    expect(warnSpy).toHaveBeenCalledWith('Received unregistered command', {
      commandId: 'unknown',
    });
    expect(sendSpy).not.toHaveBeenCalled();
  });
});

describe('YaloChatWindow get cart command', () => {
  let el: YaloChatWindow;
  let subscribeCallback: PollCallback | undefined;

  beforeEach(async () => {
    subscribeCallback = undefined;
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'subscribeToMessages'
    ).mockImplementation(function (
      this: YaloMessageRepositoryRemote,
      cb: PollCallback
    ) {
      subscribeCallback = cb;
    });
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'unsubscribeMessages'
    ).mockReturnValue();
    el = await createElement();
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  const getCartMessage = (
    request = {},
    correlationId = 'cart-1'
  ): SdkMessage => ({
    correlationId,
    timestamp: new Date(),
    getCartRequest: {
      timestamp: undefined,
      cursor: undefined,
      pageSize: 10,
      ...request,
    },
  });

  it('runs the getCart handler and sends its products back as a success response', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendGetCartResponse')
      .mockResolvedValue(new Ok(undefined));
    const products = [{ sku: 'sku-1', name: 'Water' }];
    const pageInfo = { pageSize: 10, nextCursor: 'next' };
    const handler = vi.fn().mockResolvedValue({ products, pageInfo });
    el.commands = new Map([['getCart', handler]]);

    subscribeCallback!(getCartMessage());

    await vi.waitUntil(() => sendSpy.mock.calls.length > 0);
    expect(handler).toHaveBeenCalledWith(
      expect.objectContaining({ pageSize: 10 })
    );
    expect(sendSpy).toHaveBeenCalledWith(
      'cart-1',
      'success',
      products,
      pageInfo
    );
  });

  it('sends an empty product page when the handler omits pagination metadata', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendGetCartResponse')
      .mockResolvedValue(new Ok(undefined));
    const handler = vi.fn().mockResolvedValue({ products: [] });
    el.commands = new Map([['getCart', handler]]);

    subscribeCallback!(getCartMessage());

    await vi.waitUntil(() => sendSpy.mock.calls.length > 0);
    expect(sendSpy).toHaveBeenCalledWith('cart-1', 'success', [], undefined);
  });

  it('sends an error response with no products when the handler throws', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendGetCartResponse')
      .mockResolvedValue(new Ok(undefined));
    const handler = vi.fn().mockRejectedValue(new Error('boom'));
    el.commands = new Map([['getCart', handler]]);

    subscribeCallback!(getCartMessage());

    await vi.waitUntil(() => sendSpy.mock.calls.length > 0);
    expect(sendSpy).toHaveBeenCalledWith('cart-1', 'error', [], undefined);
  });

  it('logs a warning and sends no response when no getCart handler is registered', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendGetCartResponse')
      .mockResolvedValue(new Ok(undefined));
    const warnSpy = vi.spyOn(el.logger, 'warn').mockReturnValue();

    subscribeCallback!(getCartMessage());

    await vi.waitUntil(() => warnSpy.mock.calls.length > 0);
    expect(warnSpy).toHaveBeenCalledWith('Received unregistered command', {
      commandId: 'getCart',
    });
    expect(sendSpy).not.toHaveBeenCalled();
  });

  const updateCartProductMessage = (
    request = {},
    correlationId = 'update-1'
  ): SdkMessage => ({
    correlationId,
    timestamp: new Date(),
    updateCartProductRequest: {
      sku: 'sku-1',
      units: 2,
      subunits: undefined,
      timestamp: undefined,
      ...request,
    },
  });

  it('runs the updateCartProduct handler and sends a success response', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendUpdateCartProductResponse')
      .mockResolvedValue(new Ok(undefined));
    const handler = vi.fn().mockResolvedValue(undefined);
    el.commands = new Map([['updateCartProduct', handler]]);

    subscribeCallback!(updateCartProductMessage());

    await vi.waitUntil(() => sendSpy.mock.calls.length > 0);
    expect(handler).toHaveBeenCalledWith(
      expect.objectContaining({ sku: 'sku-1', units: 2 })
    );
    expect(sendSpy).toHaveBeenCalledWith('update-1', 'success');
  });

  it('sends an error response when the updateCartProduct handler throws', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendUpdateCartProductResponse')
      .mockResolvedValue(new Ok(undefined));
    const handler = vi.fn().mockRejectedValue(new Error('boom'));
    el.commands = new Map([['updateCartProduct', handler]]);

    subscribeCallback!(updateCartProductMessage());

    await vi.waitUntil(() => sendSpy.mock.calls.length > 0);
    expect(sendSpy).toHaveBeenCalledWith('update-1', 'error');
  });

  it('logs a warning and sends no response when no updateCartProduct handler is registered', async () => {
    const sendSpy = vi
      .spyOn(el.yaloMessageRepository, 'sendUpdateCartProductResponse')
      .mockResolvedValue(new Ok(undefined));
    const warnSpy = vi.spyOn(el.logger, 'warn').mockReturnValue();

    subscribeCallback!(updateCartProductMessage());

    await vi.waitUntil(() => warnSpy.mock.calls.length > 0);
    expect(warnSpy).toHaveBeenCalledWith('Received unregistered command', {
      commandId: 'updateCartProduct',
    });
    expect(sendSpy).not.toHaveBeenCalled();
  });
});

describe('YaloChatWindow pagination', () => {
  let el: YaloChatWindow;
  let pageSpy: ReturnType<typeof vi.spyOn>;

  beforeEach(async () => {
    pageSpy = vi
      .spyOn(ChatMessageRepositoryLocal.prototype, 'getChatMessagePageDesc')
      .mockImplementation(async (cursor: number | null) => {
        if (cursor === null) {
          return new Ok({
            data: [
              ChatMessage.text({
                id: 1,
                role: 'USER',
                timestamp: new Date(2026, 0, 1),
                content: 'first',
              }),
            ],
            pageInfo: { cursor: undefined, nextCursor: 1, pageSize: 500 },
          });
        }
        return new Ok({
          data: [
            ChatMessage.text({
              id: 2,
              role: 'USER',
              timestamp: new Date(2025, 0, 1),
              content: 'second',
            }),
          ],
          pageInfo: { cursor: 1, nextCursor: undefined, pageSize: 500 },
        });
      });
    el = await createElement();
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('appends the next page when fetch-next-page is dispatched', async () => {
    await vi.waitUntil(() => getMessageList(el).chatMessages.length === 1);

    dispatchFromList(el, 'yalo-chat-fetch-next-page');

    await vi.waitUntil(() => getMessageList(el).chatMessages.length === 2);
    expect(getMessageList(el).chatMessages.map((m) => m.content)).toEqual([
      'first',
      'second',
    ]);
  });

  it('does not call the repository when there is no next cursor', async () => {
    dispatchFromList(el, 'yalo-chat-fetch-next-page');
    await vi.waitUntil(() => getMessageList(el).chatMessages.length === 2);

    pageSpy.mockClear();
    dispatchFromList(el, 'yalo-chat-fetch-next-page');
    await new Promise((resolve) => setTimeout(resolve, 30));

    expect(pageSpy).not.toHaveBeenCalled();
  });

  it('logs an error when the next page fetch fails', async () => {
    const errorSpy = vi.spyOn(el.logger, 'error');
    vi.spyOn(
      el.chatMessageRepository,
      'getChatMessagePageDesc'
    ).mockResolvedValueOnce(new Err(new Error('db down')));

    dispatchFromList(el, 'yalo-chat-fetch-next-page');

    await vi.waitUntil(() => errorSpy.mock.calls.length > 0);
    expect(errorSpy).toHaveBeenCalledWith('Unable to fetch next message page');
  });
});

describe('YaloChatWindow guidance card on first open', () => {
  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  const createWith = async (
    config: Partial<typeof baseConfig> & {
      openContext?: Record<string, unknown>;
    } = {}
  ): Promise<YaloChatWindow> => {
    const window = document.createElement('yalo-chat-window') as YaloChatWindow;
    window.config = { ...baseConfig, ...config };
    document.body.appendChild(window);
    await vi.waitUntil(() => window.yaloMessageRepository !== undefined);
    return window;
  };

  it('requests guidance cards on first open when there are no messages', async () => {
    const window = await createWith({
      openContext: { source: 'product-page', sku: '123' },
    });
    const requestSpy = vi
      .spyOn(window.yaloMessageRepository, 'requestGuidanceCard')
      .mockResolvedValue(new Ok(undefined));

    window.open = true;
    await window.updateComplete;

    await vi.waitUntil(() => requestSpy.mock.calls.length > 0);
    expect(requestSpy).toHaveBeenCalledWith(
      'chat-target',
      JSON.stringify({ source: 'product-page', sku: '123' })
    );
  });

  it('uses openContext set on the element when config.openContext is missing', async () => {
    const window = await createWith();
    window.openContext = { source: 'home-page' };
    const requestSpy = vi
      .spyOn(window.yaloMessageRepository, 'requestGuidanceCard')
      .mockResolvedValue(new Ok(undefined));

    window.open = true;
    await window.updateComplete;

    await vi.waitUntil(() => requestSpy.mock.calls.length > 0);
    expect(requestSpy).toHaveBeenCalledWith(
      'chat-target',
      JSON.stringify({ source: 'home-page' })
    );
  });

  it('does not request guidance cards when there is at least one stored message', async () => {
    vi.spyOn(
      ChatMessageRepositoryLocal.prototype,
      'getChatMessagePageDesc'
    ).mockResolvedValue(
      new Ok({
        data: [
          ChatMessage.text({
            id: 1,
            role: 'USER',
            timestamp: new Date(),
            content: 'old',
          }),
        ],
        pageInfo: { cursor: undefined, nextCursor: undefined, pageSize: 500 },
      })
    );
    const window = await createWith();
    const requestSpy = vi
      .spyOn(window.yaloMessageRepository, 'requestGuidanceCard')
      .mockResolvedValue(new Ok(undefined));

    window.open = true;
    await window.updateComplete;

    await new Promise((resolve) => setTimeout(resolve, 30));
    expect(requestSpy).not.toHaveBeenCalled();
  });

  it('requests guidance cards only once across multiple opens', async () => {
    const window = await createWith();
    const requestSpy = vi
      .spyOn(window.yaloMessageRepository, 'requestGuidanceCard')
      .mockResolvedValue(new Ok(undefined));

    window.open = true;
    await window.updateComplete;
    await vi.waitUntil(() => requestSpy.mock.calls.length === 1);

    window.open = false;
    await window.updateComplete;
    window.open = true;
    await window.updateComplete;
    await new Promise((resolve) => setTimeout(resolve, 30));

    expect(requestSpy).toHaveBeenCalledTimes(1);
  });

  it('does not request guidance cards while the chat stays closed', async () => {
    const window = await createWith();
    const requestSpy = vi
      .spyOn(window.yaloMessageRepository, 'requestGuidanceCard')
      .mockResolvedValue(new Ok(undefined));

    await new Promise((resolve) => setTimeout(resolve, 30));
    expect(requestSpy).not.toHaveBeenCalled();
  });

  it('shows the loading animation after requesting a guidance card', async () => {
    const window = await createWith();
    vi.spyOn(
      window.yaloMessageRepository,
      'requestGuidanceCard'
    ).mockResolvedValue(new Ok(undefined));

    window.open = true;
    await window.updateComplete;

    await vi.waitUntil(() => getMessageList(window).isWriting === true);
  });

  it('does not show the loading animation when the guidance card request fails', async () => {
    const window = await createWith();
    vi.spyOn(
      window.yaloMessageRepository,
      'requestGuidanceCard'
    ).mockResolvedValue(new Err(new Error('socket closed')));

    window.open = true;
    await window.updateComplete;

    await new Promise((resolve) => setTimeout(resolve, 30));
    expect(getMessageList(window).isWriting).toBe(false);
  });

  it('logs an error when the guidance card request fails', async () => {
    const window = await createWith();
    const errorSpy = vi.spyOn(window.logger, 'error');
    vi.spyOn(
      window.yaloMessageRepository,
      'requestGuidanceCard'
    ).mockResolvedValue(new Err(new Error('socket closed')));

    window.open = true;
    await window.updateComplete;

    await vi.waitUntil(() =>
      errorSpy.mock.calls.some(
        (c) => c[0] === 'Unable to request guidance cards'
      )
    );
  });
});

// A chat that has its repositories but never finishes connecting, because
// reading the stored messages never answers.
const stalledWhileConnecting = async (): Promise<YaloChatWindow> => {
  vi.spyOn(
    ChatMessageRepositoryLocal.prototype,
    'getChatMessagePageDesc'
  ).mockReturnValue(new Promise(() => {}));
  const window = document.createElement('yalo-chat-window') as YaloChatWindow;
  window.config = baseConfig;
  document.body.appendChild(window);
  await vi.waitUntil(() => window.yaloMessageRepository !== undefined);
  return window;
};

describe('YaloChatWindow clearing messages', () => {
  const sessionId = 'org-1-channel-1-anonymous';

  const seedMessage = async (
    content: string,
    session: string = sessionId
  ): Promise<void> => {
    const db = await openDb();
    try {
      await new ChatMessageRepositoryLocal(db, session).insertChatMessage(
        ChatMessage.text({ role: 'AGENT', timestamp: new Date(), content })
      );
    } finally {
      db.close();
    }
  };

  const createWith = async (
    open: boolean,
    config: typeof baseConfig = baseConfig
  ): Promise<YaloChatWindow> => {
    const window = document.createElement('yalo-chat-window') as YaloChatWindow;
    window.config = config;
    window.open = open;
    document.body.appendChild(window);
    await vi.waitUntil(() => window.yaloMessageRepository !== undefined);
    return window;
  };

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('removes the shown and the stored messages', async () => {
    await seedMessage('old');
    const window = await createWith(false);
    await vi.waitUntil(() => getMessageList(window).chatMessages.length === 1);

    await YaloChatWindowController.clearAllMessages();
    await window.updateComplete;

    expect(getMessageList(window).chatMessages).toHaveLength(0);
    expect(await countStoredMessages()).toBe(0);
  });

  it('removes the messages of every session', async () => {
    await seedMessage('mine');
    await seedMessage('other', 'org-2-channel-2-anonymous');

    await YaloChatWindowController.clearAllMessages();

    expect(await countStoredMessages()).toBe(0);
  });

  it('empties every chat on the page', async () => {
    await seedMessage('first');
    await seedMessage('second', 'org-1-channel-2-anonymous');
    const first = await createWith(false);
    const second = await createWith(false, {
      ...baseConfig,
      channelId: 'channel-2',
    });
    await vi.waitUntil(
      () =>
        getMessageList(first).chatMessages.length === 1 &&
        getMessageList(second).chatMessages.length === 1
    );

    await YaloChatWindowController.clearAllMessages();
    await Promise.all([first.updateComplete, second.updateComplete]);

    expect([
      getMessageList(first).chatMessages,
      getMessageList(second).chatMessages,
    ]).toMatchObject([[], []]);
  });

  it('greets the user again when the open chat is cleared', async () => {
    const requestSpy = vi
      .spyOn(YaloMessageRepositoryRemote.prototype, 'requestGuidanceCard')
      .mockResolvedValue(new Ok(undefined));
    await seedMessage('old');
    const window = await createWith(true);
    await vi.waitUntil(() => getMessageList(window).chatMessages.length === 1);

    await YaloChatWindowController.clearAllMessages();

    expect(requestSpy).toHaveBeenCalledTimes(1);
  });

  it('greets the user on the next open when a closed chat is cleared', async () => {
    const requestSpy = vi
      .spyOn(YaloMessageRepositoryRemote.prototype, 'requestGuidanceCard')
      .mockResolvedValue(new Ok(undefined));
    await seedMessage('old');
    const window = await createWith(false);
    await vi.waitUntil(() => getMessageList(window).chatMessages.length === 1);

    await YaloChatWindowController.clearAllMessages();
    expect(requestSpy).not.toHaveBeenCalled();
    window.open = true;

    await vi.waitUntil(() => requestSpy.mock.calls.length === 1);
  });

  it('does not greet twice when the chat was already empty', async () => {
    const requestSpy = vi
      .spyOn(YaloMessageRepositoryRemote.prototype, 'requestGuidanceCard')
      .mockResolvedValue(new Ok(undefined));
    await createWith(true);
    await vi.waitUntil(() => requestSpy.mock.calls.length === 1);

    await YaloChatWindowController.clearAllMessages();

    expect(requestSpy).toHaveBeenCalledTimes(1);
  });

  it('waits for the window to finish connecting before emptying it', async () => {
    await seedMessage('old');
    const window = document.createElement('yalo-chat-window') as YaloChatWindow;
    window.config = baseConfig;
    document.body.appendChild(window);

    await YaloChatWindowController.clearAllMessages();
    await window.updateComplete;

    expect(getMessageList(window).chatMessages).toHaveLength(0);
    expect(await countStoredMessages()).toBe(0);
  });

  it('does not wait for a chat removed before it finished connecting', async () => {
    const window = await stalledWhileConnecting();
    const wiped = vi.spyOn(ChatMessageRepositoryLocal, 'clearAll');

    const clearing = YaloChatWindowController.clearAllMessages();
    await vi.waitUntil(() => wiped.mock.results.length === 1);
    await new Promise((resolve) => setTimeout(resolve));
    window.remove();

    await expect(clearing).resolves.toBeUndefined();
  });

  it('keeps the messages and logs an error when storage fails', async () => {
    await seedMessage('old');
    const window = await createWith(false);
    await vi.waitUntil(() => getMessageList(window).chatMessages.length === 1);
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
    vi.spyOn(ChatMessageRepositoryLocal, 'clearAll').mockResolvedValue(
      new Err(new Error('storage failed'))
    );

    await YaloChatWindowController.clearAllMessages();

    expect(getMessageList(window).chatMessages).toHaveLength(1);
    expect(errorSpy).toHaveBeenCalledWith(
      'Unable to clear messages',
      expect.anything()
    );
  });
});

describe('YaloChatWindow logging out', () => {
  const sessionId = 'org-1-channel-1-anonymous';

  const seedSession = async (session: string = sessionId): Promise<void> => {
    const db = await openDb();
    try {
      await new ChatMessageRepositoryLocal(db, session).insertChatMessage(
        ChatMessage.text({
          role: 'AGENT',
          timestamp: new Date(),
          content: 'old',
        })
      );
      await new Promise<void>((resolve, reject) => {
        const tx = db.transaction('session', 'readwrite');
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
        tx.objectStore('session').put(
          {
            accessToken: 'access',
            refreshToken: 'refresh',
            expiresAt: Date.now() + 60 * 60 * 1000,
          },
          `token:${session}`
        );
      });
    } finally {
      db.close();
    }
  };

  const createWith = async (open: boolean): Promise<YaloChatWindow> => {
    const window = document.createElement('yalo-chat-window') as YaloChatWindow;
    window.config = baseConfig;
    window.open = open;
    document.body.appendChild(window);
    await vi.waitUntil(() => window.yaloMessageRepository !== undefined);
    return window;
  };

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('does not wait for a chat removed before it finished connecting', async () => {
    const window = await stalledWhileConnecting();
    const wiped = vi.spyOn(TokenRepositoryLocal, 'clearAll');

    const loggingOut = YaloChatWindowController.logout();
    await vi.waitUntil(() => wiped.mock.results.length === 1);
    await new Promise((resolve) => setTimeout(resolve));
    window.remove();

    await expect(loggingOut).resolves.toBeUndefined();
  });

  it('removes every stored message and token', async () => {
    await seedSession();
    await seedSession('org-2-channel-2-anonymous');

    await YaloChatWindowController.logout();

    expect({
      messages: await countStoredMessages(),
      tokens: await readStoredTokenKeys(),
    }).toMatchObject({ messages: 0, tokens: [] });
  });

  it('empties the chat and reconnects it', async () => {
    await seedSession();
    const subscribeSpy = vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'subscribeToMessages'
    );
    const unsubscribeSpy = vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'unsubscribeMessages'
    );
    const window = await createWith(false);
    await vi.waitUntil(() => getMessageList(window).chatMessages.length === 1);

    await YaloChatWindowController.logout();
    await window.updateComplete;

    expect({
      shown: getMessageList(window).chatMessages,
      unsubscribed: unsubscribeSpy.mock.calls.length,
      subscribed: subscribeSpy.mock.calls.length,
    }).toMatchObject({ shown: [], unsubscribed: 1, subscribed: 2 });
  });

  it('greets the new person even when the chat was empty', async () => {
    const requestSpy = vi
      .spyOn(YaloMessageRepositoryRemote.prototype, 'requestGuidanceCard')
      .mockResolvedValue(new Ok(undefined));
    await createWith(true);
    await vi.waitUntil(() => requestSpy.mock.calls.length === 1);

    await YaloChatWindowController.logout();

    expect(requestSpy).toHaveBeenCalledTimes(2);
  });

  it('keeps the chat and logs an error when storage fails', async () => {
    await seedSession();
    const window = await createWith(false);
    await vi.waitUntil(() => getMessageList(window).chatMessages.length === 1);
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
    vi.spyOn(TokenRepositoryLocal, 'clearAll').mockResolvedValue(
      new Err(new Error('storage failed'))
    );

    await YaloChatWindowController.logout();

    expect(getMessageList(window).chatMessages).toHaveLength(1);
    expect(errorSpy).toHaveBeenCalledWith(
      'Unable to log out',
      expect.anything()
    );
  });
});

describe('YaloChatWindow logLevel config', () => {
  afterEach(async () => {
    document.body.innerHTML = '';
    await clearDb();
  });

  it('keeps the logger at warn when no logLevel is provided', async () => {
    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = baseConfig;
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);

    expect(el.logger.currentLevel).toBe('warn');
  });

  it('applies the logLevel from config when provided', async () => {
    const el = document.createElement('yalo-chat-window') as YaloChatWindow;
    el.config = { ...baseConfig, logLevel: 'debug' };
    document.body.appendChild(el);
    await vi.waitUntil(() => el.yaloMessageRepository !== undefined);

    expect(el.logger.currentLevel).toBe('debug');
  });
});

describe('YaloChatWindow cross-tab sync', () => {
  let el: YaloChatWindow;

  beforeEach(async () => {
    el = await createElement();
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('picks up messages written to storage by another tab when the document becomes visible', async () => {
    const inserted = await el.chatMessageRepository.insertChatMessage(
      ChatMessage.text({
        role: 'USER',
        timestamp: new Date(),
        content: 'from another tab',
      })
    );
    expect(inserted.ok).toBe(true);
    expect(getMessageList(el).chatMessages).toHaveLength(0);

    document.dispatchEvent(new Event('visibilitychange'));

    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0]?.content === 'from another tab'
    );
  });

  it('reflects status changes made to messages in storage on the next sync', async () => {
    const inserted = await el.chatMessageRepository.insertChatMessage(
      ChatMessage.text({
        role: 'USER',
        timestamp: new Date(),
        content: 'pending',
        status: 'IN_PROGRESS',
      })
    );
    expect(inserted.ok).toBe(true);
    const stored = (inserted as { value: ChatMessage }).value;

    document.dispatchEvent(new Event('visibilitychange'));
    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0]?.status === 'IN_PROGRESS'
    );

    await el.chatMessageRepository.replaceChatMessage(
      new ChatMessage({ ...stored, status: 'DELIVERED' })
    );

    document.dispatchEvent(new Event('visibilitychange'));
    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0]?.status === 'DELIVERED'
    );
    expect(getMessageList(el).chatMessages).toHaveLength(1);
  });

  it('does not sync while the document is hidden', async () => {
    const visibilitySpy = vi
      .spyOn(document, 'visibilityState', 'get')
      .mockReturnValue('hidden');

    await el.chatMessageRepository.insertChatMessage(
      ChatMessage.text({
        role: 'USER',
        timestamp: new Date(),
        content: 'should not appear',
      })
    );

    document.dispatchEvent(new Event('visibilitychange'));
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(getMessageList(el).chatMessages).toHaveLength(0);

    visibilitySpy.mockRestore();
  });

  it('stops syncing after the element is removed from the DOM', async () => {
    const pageSpy = vi.spyOn(
      el.chatMessageRepository,
      'getChatMessagePageDesc'
    );

    el.remove();
    document.dispatchEvent(new Event('visibilitychange'));
    await new Promise((resolve) => setTimeout(resolve, 50));

    expect(pageSpy).not.toHaveBeenCalled();
  });
});

describe('YaloChatWindow icon overrides', () => {
  const icons = {
    send: 'https://cdn.test/send.svg',
    mic: 'https://cdn.test/mic.svg',
    attachment: 'https://cdn.test/attachment.svg',
    close: 'https://cdn.test/close.svg',
    play: 'https://cdn.test/play.svg',
    pause: 'https://cdn.test/pause.svg',
    document: 'https://cdn.test/document.svg',
    arrowForward: 'https://cdn.test/arrow.svg',
    check: 'https://cdn.test/check.svg',
    error: 'https://cdn.test/error.svg',
  };

  // Walks the whole widget across shadow boundaries and returns the set of
  // src values used by overridden icons (rendered as <img class="yalo-icon-img">).
  const collectIconImgSrcs = (root: ParentNode): Set<string> => {
    const srcs = new Set<string>();
    const visit = (node: ParentNode) => {
      node
        .querySelectorAll<HTMLImageElement>('img.yalo-icon-img')
        .forEach((img) => srcs.add(img.getAttribute('src') ?? ''));
      node.querySelectorAll('*').forEach((el) => {
        const shadow = (el as HTMLElement).shadowRoot;
        if (shadow) {
          visit(shadow);
        }
      });
    };
    visit(root);
    return srcs;
  };

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('renders every overridden icon as an image across the composed widget', async () => {
    // No incoming messages, so the seeded conversation below is the only source
    // of message-list content and the window never re-renders over it.
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'subscribeToMessages'
    ).mockImplementation(() => {});

    const win = document.createElement('yalo-chat-window') as YaloChatWindow;
    win.config = { ...baseConfig, icons };
    document.body.appendChild(win);
    await vi.waitUntil(() => win.yaloMessageRepository !== undefined);
    await win.updateComplete;

    // Seed one message of each icon-bearing type directly on the list child.
    const list = win.shadowRoot!.querySelector(
      'yalo-chat-message-list'
    ) as unknown as {
      chatMessages: ChatMessage[];
      updateComplete: Promise<unknown>;
    };
    list.chatMessages = [
      ChatMessage.voice({
        id: 1,
        role: 'USER',
        timestamp: new Date(0),
        fileName: 'voice.webm',
        amplitudes: [1, 2, 3],
        duration: 1,
      }),
      ChatMessage.attachment({
        id: 2,
        role: 'USER',
        timestamp: new Date(0),
        fileName: 'doc.pdf',
      }),
      ChatMessage.text({
        id: 3,
        role: 'USER',
        timestamp: new Date(0),
        content: 'oops',
        status: 'ERROR',
      }),
      ChatMessage.text({
        id: 4,
        role: 'AGENT',
        timestamp: new Date(0),
        content: 'Check this out',
        buttons: [{ text: 'Open', type: 'link', url: 'https://example.com' }],
      }),
      ChatMessage.productConfirmation({
        id: 5,
        role: 'AGENT',
        timestamp: new Date(0),
        header: 'Confirm',
        content: 'Add this product?',
        footer: 'Go to cart',
        button: { text: 'Confirm' },
        product: new Product({
          sku: 'sku-1',
          name: 'Product',
          price: 1,
          unitName: 'unit',
        }),
        status: 'CLICKED',
      }),
    ];
    await list.updateComplete;

    // Icons present in this layout. The footer action button shows the mic
    // icon while the input is empty; send is exercised separately below since
    // the two share one render site and never appear at the same time.
    const expectedIcons = [
      icons.close,
      icons.attachment,
      icons.mic,
      icons.play,
      icons.document,
      icons.error,
      icons.arrowForward,
      icons.check,
    ];
    await vi.waitUntil(() => {
      const srcs = collectIconImgSrcs(win.shadowRoot!);
      return expectedIcons.every((src) => srcs.has(src));
    });
    const srcs = collectIconImgSrcs(win.shadowRoot!);
    for (const src of expectedIcons) {
      expect(srcs.has(src)).toBe(true);
    }

    // The header close icon renders as an <img>, not the font span.
    expect(
      win
        .shadowRoot!.querySelector('yalo-chat-header')!
        .shadowRoot!.querySelector('.yalo-icon')
    ).toBeNull();

    // Typing flips the action button to the send icon, exercising that key too.
    const footer = win.shadowRoot!.querySelector(
      'yalo-chat-footer'
    ) as LitElement;
    await footer.updateComplete;
    const input = footer.shadowRoot!.querySelector(
      '.chat-input'
    ) as HTMLElement;
    input.textContent = 'hi';
    input.dispatchEvent(new Event('input', { bubbles: true, composed: true }));
    await footer.updateComplete;

    await vi.waitUntil(() =>
      collectIconImgSrcs(win.shadowRoot!).has(icons.send)
    );
    expect(collectIconImgSrcs(win.shadowRoot!).has(icons.send)).toBe(true);
  });
});

describe('YaloChatWindow message feedback', () => {
  let el: YaloChatWindow;
  let subscribeCallback: PollCallback | undefined;

  const mockSubscription = (): void => {
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'subscribeToMessages'
    ).mockImplementation(function (
      this: YaloMessageRepositoryRemote,
      cb: PollCallback
    ) {
      subscribeCallback = cb;
    });
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'unsubscribeMessages'
    ).mockReturnValue();
  };

  // Replies can only be rated after the person has said something.
  const receiveAgentMessage = async (): Promise<void> => {
    subscribeCallback!([
      ChatMessage.text({
        role: 'USER',
        timestamp: new Date(Date.now() - 1000),
        content: 'Hi',
        wiId: 'wi-0',
      }),
    ]);
    await vi.waitUntil(() => getMessageList(el).chatMessages.length === 1);
    subscribeCallback!([
      ChatMessage.text({
        role: 'AGENT',
        timestamp: new Date(),
        content: 'How can I help?',
        wiId: 'wi-1',
      }),
    ]);
    await vi.waitUntil(() => getMessageList(el).chatMessages.length === 2);
  };

  const getFeedbackButton = async (
    label: 'Good response' | 'Bad response'
  ): Promise<HTMLButtonElement> => {
    const list = el.shadowRoot!.querySelector(
      'yalo-chat-message-list'
    ) as LitElement;
    await list.updateComplete;
    const assistant = list.shadowRoot!.querySelector(
      'yalo-chat-assistant-message'
    ) as LitElement;
    await assistant.updateComplete;
    return assistant.shadowRoot!.querySelector(
      `button[aria-label="${label}"]`
    ) as HTMLButtonElement;
  };

  const storedFeedback = (): Promise<unknown> =>
    readAll('chatMessage', (store) => store.getAll()).then(
      (records) =>
        (records as ChatMessage[]).find((record) => record.wiId === 'wi-1')
          ?.feedback
    );

  beforeEach(async () => {
    subscribeCallback = undefined;
    mockSubscription();
    el = await createElement();
    await receiveAgentMessage();
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('selects thumbs up, sends it for the server message id and stores it', async () => {
    const send = vi
      .spyOn(el.yaloMessageRepository, 'sendMessageFeedback')
      .mockResolvedValue(new Ok(undefined));

    (await getFeedbackButton('Good response')).click();

    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0].feedback === 'thumbsUp'
    );
    expect(send).toHaveBeenCalledWith('wi-1', 'thumbsUp');
    await vi.waitUntil(async () => (await storedFeedback()) === 'thumbsUp');
    expect((await getFeedbackButton('Good response')).ariaPressed).toBe('true');
    expect((await getFeedbackButton('Bad response')).ariaPressed).toBe('false');
  });

  it('switches from thumbs up to thumbs down', async () => {
    const send = vi
      .spyOn(el.yaloMessageRepository, 'sendMessageFeedback')
      .mockResolvedValue(new Ok(undefined));

    (await getFeedbackButton('Good response')).click();
    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0].feedback === 'thumbsUp'
    );
    (await getFeedbackButton('Bad response')).click();

    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0].feedback === 'thumbsDown'
    );
    expect(send).toHaveBeenLastCalledWith('wi-1', 'thumbsDown');
  });

  it('clears the rating when the selected button is clicked again', async () => {
    const send = vi
      .spyOn(el.yaloMessageRepository, 'sendMessageFeedback')
      .mockResolvedValue(new Ok(undefined));

    (await getFeedbackButton('Bad response')).click();
    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0].feedback === 'thumbsDown'
    );
    (await getFeedbackButton('Bad response')).click();

    await vi.waitUntil(() => send.mock.calls.length === 2);
    expect(send).toHaveBeenLastCalledWith('wi-1', undefined);
    expect(getMessageList(el).chatMessages[0].feedback).toBeUndefined();
    await vi.waitUntil(async () => (await storedFeedback()) === undefined);
  });

  it('puts the previous rating back when sending fails', async () => {
    const errorSpy = vi.spyOn(el.logger, 'error');
    vi.spyOn(el.yaloMessageRepository, 'sendMessageFeedback').mockResolvedValue(
      new Err(new Error('offline'))
    );

    (await getFeedbackButton('Good response')).click();

    await vi.waitUntil(() =>
      errorSpy.mock.calls.some(
        ([message]) => message === 'Unable to send message feedback'
      )
    );
    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0].feedback === undefined
    );
    await vi.waitUntil(async () => (await storedFeedback()) === undefined);
  });

  it('keeps a newer rating when an older one fails to send', async () => {
    let failFirst: (error: Error) => void = () => {};
    vi.spyOn(el.yaloMessageRepository, 'sendMessageFeedback')
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            failFirst = (error) => resolve(new Err(error));
          })
      )
      .mockResolvedValue(new Ok(undefined));

    (await getFeedbackButton('Good response')).click();
    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0].feedback === 'thumbsUp'
    );
    (await getFeedbackButton('Bad response')).click();
    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0].feedback === 'thumbsDown'
    );
    failFirst(new Error('offline'));
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(getMessageList(el).chatMessages[0].feedback).toBe('thumbsDown');
  });

  it('keeps the rating in the conversation after a reload', async () => {
    vi.spyOn(el.yaloMessageRepository, 'sendMessageFeedback').mockResolvedValue(
      new Ok(undefined)
    );
    (await getFeedbackButton('Good response')).click();
    await vi.waitUntil(async () => (await storedFeedback()) === 'thumbsUp');

    document.body.innerHTML = '';
    el = await createElement();

    await vi.waitUntil(
      () => getMessageList(el).chatMessages[0]?.feedback === 'thumbsUp'
    );
  });

  it('logs when the rating cannot be stored locally but still sends it', async () => {
    const errorSpy = vi.spyOn(el.logger, 'error');
    vi.spyOn(el.chatMessageRepository, 'replaceChatMessage').mockResolvedValue(
      new Err(new Error('quota'))
    );
    const send = vi
      .spyOn(el.yaloMessageRepository, 'sendMessageFeedback')
      .mockResolvedValue(new Ok(undefined));

    (await getFeedbackButton('Good response')).click();

    await vi.waitUntil(() => send.mock.calls.length === 1);
    expect(errorSpy).toHaveBeenCalledWith(
      'Unable to persist message feedback locally',
      expect.anything()
    );
    expect(getMessageList(el).chatMessages[0].feedback).toBe('thumbsUp');
  });

  it('ignores feedback for a message that has no server id', async () => {
    const send = vi.spyOn(el.yaloMessageRepository, 'sendMessageFeedback');

    dispatchFromList(el, 'yalo-chat-message-feedback', {
      message: ChatMessage.text({
        id: 99,
        role: 'AGENT',
        timestamp: new Date(),
        content: 'local only',
      }),
      feedback: 'thumbsUp',
    });
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(send).not.toHaveBeenCalled();
  });
});

describe('YaloChatWindow postback button selection', () => {
  let el: YaloChatWindow;
  let subscribeCallback: PollCallback | undefined;

  const mockSubscription = (): void => {
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'subscribeToMessages'
    ).mockImplementation(function (
      this: YaloMessageRepositoryRemote,
      cb: PollCallback
    ) {
      subscribeCallback = cb;
    });
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'unsubscribeMessages'
    ).mockReturnValue();
  };

  const agentMessage = (): ChatMessage | undefined =>
    getMessageList(el).chatMessages.find((m) => m.wiId === 'wi-buttons');

  // Texts of the buttons marked as selected, in order.
  const selectedTexts = (message?: ChatMessage): string[] =>
    (message?.buttons ?? [])
      .filter((button) => button.selected === true)
      .map((button) => button.text);

  const shownSelection = (): string => selectedTexts(agentMessage()).join(',');

  const clickPostback = async (text: string): Promise<void> => {
    const list = el.shadowRoot!.querySelector(
      'yalo-chat-message-list'
    ) as LitElement;
    await list.updateComplete;
    const assistant = list.shadowRoot!.querySelector(
      'yalo-chat-assistant-message'
    ) as LitElement;
    await assistant.updateComplete;
    const button = Array.from(
      assistant.shadowRoot!.querySelectorAll<HTMLButtonElement>(
        '.buttons button'
      )
    ).find((b) => b.textContent?.trim() === text);
    button!.click();
  };

  const storedSelection = (): Promise<unknown> =>
    readAll('chatMessage', (store) => store.getAll()).then((records) =>
      selectedTexts(
        (records as ChatMessage[]).find(
          (record) => record.wiId === 'wi-buttons'
        )
      ).join(',')
    );

  beforeEach(async () => {
    subscribeCallback = undefined;
    mockSubscription();
    el = await createElement();
    vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockImplementation(
      async (message) => new Ok(message)
    );
    subscribeCallback!([
      ChatMessage.text({
        role: 'AGENT',
        timestamp: new Date(),
        content: 'Pick one',
        wiId: 'wi-buttons',
        buttons: [
          { text: 'Yes', type: 'postback' },
          { text: 'No', type: 'postback' },
        ],
      }),
    ]);
    await vi.waitUntil(() => agentMessage() !== undefined);
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('selects the clicked postback, stores it and sends its text', async () => {
    await clickPostback('Yes');

    await vi.waitUntil(() => shownSelection() === 'Yes');
    await vi.waitUntil(async () => (await storedSelection()) === 'Yes');
    await vi.waitUntil(() =>
      getMessageList(el).chatMessages.some(
        (m) => m.role === 'USER' && m.content === 'Yes'
      )
    );
  });

  it('moves the selection when another postback is clicked', async () => {
    await clickPostback('Yes');
    await vi.waitUntil(() => shownSelection() === 'Yes');

    await clickPostback('No');

    await vi.waitUntil(() => shownSelection() === 'No');
    await vi.waitUntil(async () => (await storedSelection()) === 'No');
  });

  it('keeps the selection after a reload', async () => {
    await clickPostback('No');
    await vi.waitUntil(async () => (await storedSelection()) === 'No');

    document.body.innerHTML = '';
    el = await createElement();

    await vi.waitUntil(() => shownSelection() === 'No');
  });

  it('logs when the selection cannot be stored locally but still shows it', async () => {
    const errorSpy = vi.spyOn(el.logger, 'error');
    vi.spyOn(el.chatMessageRepository, 'replaceChatMessage').mockResolvedValue(
      new Err(new Error('quota'))
    );

    await clickPostback('Yes');

    await vi.waitUntil(() =>
      errorSpy.mock.calls.some(
        ([message]) => message === 'Unable to persist selected button locally'
      )
    );
    expect(agentMessage()).toMatchObject({
      buttons: [
        { text: 'Yes', selected: true },
        { text: 'No', selected: false },
      ],
    });
  });
});

describe('YaloChatWindow carousel button selection', () => {
  let el: YaloChatWindow;
  let subscribeCallback: PollCallback | undefined;

  const longLabel = 'Add this product to my cart';

  const carousel = (): ChatMessage | undefined =>
    getMessageList(el).chatMessages.find((m) => m.wiId === 'wi-carousel');

  // Every selected button as "card:label", in card order.
  const selection = (message?: ChatMessage): string =>
    (message?.carouselItems ?? [])
      .flatMap((item, card) =>
        item.buttons
          .filter((button) => button.selected === true)
          .map((button) => `${card}:${button.text}`)
      )
      .join(',');

  const cardButtons = async (): Promise<HTMLElement[][]> => {
    const list = el.shadowRoot!.querySelector(
      'yalo-chat-message-list'
    ) as LitElement;
    await list.updateComplete;
    const assistant = list.shadowRoot!.querySelector(
      'yalo-chat-assistant-message'
    ) as LitElement;
    await assistant.updateComplete;
    const cards = assistant.shadowRoot!.querySelector(
      'yalo-chat-carousel-message'
    ) as LitElement;
    await cards.updateComplete;
    return Array.from(cards.shadowRoot!.querySelectorAll('.card')).map((card) =>
      Array.from(card.querySelectorAll<HTMLElement>('.buttons > *'))
    );
  };

  const pressed = async (): Promise<string[][]> =>
    (await cardButtons()).map((buttons) =>
      buttons.map((b) => b.getAttribute('aria-pressed') ?? 'none')
    );

  const storedSelection = (): Promise<string> =>
    readAll('chatMessage', (store) => store.getAll()).then((records) =>
      selection(
        (records as ChatMessage[]).find(
          (record) => record.wiId === 'wi-carousel'
        )
      )
    );

  const card = (title: string, buttons: MessageButton[]) => ({
    title,
    media: { type: 'image' as const, url: `https://cdn.test/${title}.png` },
    buttons,
  });

  beforeEach(async () => {
    subscribeCallback = undefined;
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'subscribeToMessages'
    ).mockImplementation(function (
      this: YaloMessageRepositoryRemote,
      cb: PollCallback
    ) {
      subscribeCallback = cb;
    });
    vi.spyOn(
      YaloMessageRepositoryRemote.prototype,
      'unsubscribeMessages'
    ).mockReturnValue();
    el = await createElement();
    vi.spyOn(el.yaloMessageRepository, 'insertMessage').mockImplementation(
      async (message) => new Ok(message)
    );
    subscribeCallback!([
      ChatMessage.carousel({
        role: 'AGENT',
        timestamp: new Date(),
        wiId: 'wi-carousel',
        carouselItems: [
          card('cola', [
            { text: 'Add to cart', type: 'postback' },
            { text: 'Details', type: 'link', url: 'https://shop.test/cola' },
          ]),
          card('soda', [
            { text: 'Add to cart', type: 'postback' },
            { text: longLabel, type: 'reply' },
          ]),
        ],
      }),
    ]);
    await vi.waitUntil(() => carousel() !== undefined);
  });

  afterEach(async () => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
    await clearDb();
  });

  it('highlights only the tapped button on the tapped card', async () => {
    (await cardButtons())[1][0].click();

    await vi.waitUntil(() => selection(carousel()) === '1:Add to cart');
    await vi.waitUntil(
      async () =>
        JSON.stringify(await pressed()) ===
        JSON.stringify([
          ['false', 'none'],
          ['true', 'false'],
        ])
    );
    await vi.waitUntil(
      async () => (await storedSelection()) === '1:Add to cart'
    );
  });

  it('moves the highlight to another card and sends the full label', async () => {
    (await cardButtons())[1][0].click();
    await vi.waitUntil(() => selection(carousel()) === '1:Add to cart');

    (await cardButtons())[1][1].click();

    await vi.waitUntil(() => selection(carousel()) === `1:${longLabel}`);
    await vi.waitUntil(() =>
      getMessageList(el).chatMessages.some(
        (m) => m.role === 'USER' && m.content === longLabel
      )
    );
  });

  it('never highlights a link button', async () => {
    const [[, link]] = await cardButtons();

    expect(link.tagName).toBe('A');
    expect(link.hasAttribute('aria-pressed')).toBe(false);
  });

  it('keeps the selection after a reload', async () => {
    (await cardButtons())[0][0].click();
    await vi.waitUntil(
      async () => (await storedSelection()) === '0:Add to cart'
    );

    document.body.innerHTML = '';
    el = await createElement();

    await vi.waitUntil(() => selection(carousel()) === '0:Add to cart');
  });
});
