// The tab's one live connection: who is told what, and when topics are joined and left.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

interface FakeSubscription {
  topic: string;
  handler: (message: { body: string }) => void;
  unsubscribed: boolean;
  unsubscribe: () => void;
}

const instances: FakeClient[] = [];
class FakeClient {
  connected = false;
  onConnect?: () => void;
  onWebSocketClose?: () => void;
  subscriptions: FakeSubscription[] = [];
  deactivated = false;
  options: Record<string, unknown>;
  constructor(options: Record<string, unknown>) {
    this.options = options;
    instances.push(this);
  }
  activate() {}
  deactivate() {
    this.deactivated = true;
    return Promise.resolve();
  }
  subscribe(topic: string, handler: (message: { body: string }) => void) {
    const subscription: FakeSubscription = {
      topic,
      handler,
      unsubscribed: false,
      unsubscribe() {
        this.unsubscribed = true;
      },
    };
    this.subscriptions.push(subscription);
    return subscription;
  }
  /** The connection opens. */
  open() {
    this.connected = true;
    this.onConnect?.();
  }
  /** The connection drops. */
  drop() {
    this.connected = false;
    this.onWebSocketClose?.();
  }
}
vi.mock('@stomp/stompjs', () => ({ Client: FakeClient }));

let live: typeof import('./liveStream');
const client = () => instances[instances.length - 1]!;
const send = (topic: string, body: unknown) =>
  client()
    .subscriptions.filter((s) => s.topic === topic && !s.unsubscribed)
    .forEach((s) => s.handler({ body: typeof body === 'string' ? body : JSON.stringify(body) }));

beforeEach(async () => {
  instances.length = 0;
  vi.resetModules();
  live = await import('./liveStream');
});
afterEach(() => live.stopLiveStream());

describe('Live stream', () => {
  it('connects to this page’s own address, once', () => {
    live.startLiveStream();
    live.startLiveStream();

    expect(instances).toHaveLength(1);
    expect(client().options.brokerURL).toBe(`ws://${window.location.host}/ws`);
    expect(client().options.reconnectDelay).toBe(5000);
  });

  it('tells a listener the state now and on every change', () => {
    const states: boolean[] = [];
    const stop = live.onLiveStreamState((up) => states.push(up));
    live.startLiveStream();

    client().open();
    client().drop();
    stop();
    client().open();

    expect(states).toEqual([false, true, false]);
  });

  it('delivers a status event of its own application only', () => {
    const seen: unknown[] = [];
    live.subscribeStatus(7, (event) => seen.push(event));
    live.startLiveStream();
    client().open();

    send('/topic/application-status/7', { applicationId: 7, online: true, transitionedAt: 'x' });
    send('/topic/application-status/8', { applicationId: 8, online: true, transitionedAt: 'y' });

    expect(seen).toEqual([{ applicationId: 7, online: true, transitionedAt: 'x' }]);
    expect(client().subscriptions.map((s) => s.topic)).toEqual(['/topic/application-status/7']);
  });

  it('delivers health readings from their own topic', () => {
    const seen: unknown[] = [];
    live.subscribeHealth(7, (health) => seen.push(health));
    live.startLiveStream();
    client().open();

    send('/topic/application-health/7', { monitored: true });

    expect(seen).toEqual([{ monitored: true }]);
  });

  it('joins a topic that was asked for before the connection was up', () => {
    live.subscribeStatus(7, () => {});
    live.startLiveStream();
    expect(client().subscriptions).toHaveLength(0);

    client().open();

    expect(client().subscriptions).toHaveLength(1);
  });

  it('joins a topic once however many watch it, and leaves when the last stops', () => {
    live.startLiveStream();
    client().open();
    const first: unknown[] = [];
    const second: unknown[] = [];
    const stopFirst = live.subscribeStatus(7, (e) => first.push(e));
    const stopSecond = live.subscribeStatus(7, (e) => second.push(e));
    expect(client().subscriptions).toHaveLength(1);

    send('/topic/application-status/7', { online: true });
    stopFirst();
    send('/topic/application-status/7', { online: false });
    expect(client().subscriptions[0]!.unsubscribed).toBe(false);
    stopSecond();

    expect([first.length, second.length]).toEqual([1, 2]);
    expect(client().subscriptions[0]!.unsubscribed).toBe(true);
  });

  it('joins every watched topic again after the connection comes back', () => {
    live.subscribeStatus(7, () => {});
    live.subscribeHealth(7, () => {});
    live.startLiveStream();
    client().open();
    client().drop();

    client().open();

    expect(client().subscriptions.map((s) => s.topic)).toEqual([
      '/topic/application-status/7',
      '/topic/application-health/7',
      '/topic/application-status/7',
      '/topic/application-health/7',
    ]);
  });

  it('ignores a message that is not JSON', () => {
    const seen: unknown[] = [];
    live.subscribeStatus(7, (e) => seen.push(e));
    live.startLiveStream();
    client().open();

    send('/topic/application-status/7', 'not json');

    expect(seen).toEqual([]);
  });

  it('closes the connection on stop, and tells the listeners', () => {
    const states: boolean[] = [];
    live.onLiveStreamState((up) => states.push(up));
    live.startLiveStream();
    client().open();

    live.stopLiveStream();

    expect(client().deactivated).toBe(true);
    expect(states.at(-1)).toBe(false);
    live.startLiveStream();
    expect(instances).toHaveLength(2);
  });
});
