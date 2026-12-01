import { useEffect, useRef, useState } from 'react';
import { isNearBottom } from '@/lib/scroll';

/**
 * Keeps a log scrolled to its newest line, until the reader scrolls up to read older ones. "Jump to
 * latest" starts following again.
 *
 * @param lines the application log lines, and `audit` the audit rows shown: following scrolls down
 *   again each time either changes
 * @param source the viewer's source: a new one is measured again
 */
export function useFollowBottom(lines: string[], audit: unknown[], source: string) {
  const [autoFollow, setAutoFollow] = useState(true);
  const scrollRef = useRef<HTMLDivElement>(null);

  const contentRef = useRef<HTMLDivElement>(null);
  const autoFollowRef = useRef(autoFollow);
  const lastAutoScrollAt = useRef(0);
  useEffect(() => {
    autoFollowRef.current = autoFollow;
  }, [autoFollow]);

  function scrollToBottom() {
    const el = scrollRef.current;
    if (!el) return;
    lastAutoScrollAt.current = Date.now();
    el.scrollTop = el.scrollHeight;
  }

  useEffect(() => {
    if (autoFollow) scrollToBottom();
  }, [lines, audit, autoFollow]);

  // While following, keep pinned to the bottom when the content grows after the
  // scroll (web fonts swapping in, rows wrapping at a new width, late layout).
  useEffect(() => {
    const content = contentRef.current;
    if (!content || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(() => {
      if (autoFollowRef.current) scrollToBottom();
    });
    observer.observe(content);
    return () => observer.disconnect();
  }, [source]);

  // Scrolling up to read older lines pauses auto-follow; being at the bottom does not.
  // Scroll events caused by our own scroll-to-bottom are ignored: if layout shifts
  // right after we scroll, the event would otherwise misread that as the user leaving the bottom.
  const handleScroll = () => {
    if (Date.now() - lastAutoScrollAt.current < 250) return;
    if (scrollRef.current && !isNearBottom(scrollRef.current)) {
      setAutoFollow(false);
    }
  };

  return { scrollRef, contentRef, autoFollow, setAutoFollow, handleScroll, scrollToBottom };
}
