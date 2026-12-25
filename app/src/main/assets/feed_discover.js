(() => {
  const dark = window.__graceFeedDark === true;
  const bg = dark ? '#202124' : '#FFFFFF';
  const buttonBg = dark ? '#303134' : '#F1F3F4';
  const buttonBorder = dark ? '#5F6368' : '#DADCE0';
  const buttonText = dark ? '#E8EAED' : '#202124';
  const loadMoreLabel = window.__graceLoadMoreLabel || 'Load More Stories';

  const ensureStyle = () => {
    let style = document.getElementById('grace-feed-style');
    if (!style) {
      style = document.createElement('style');
      style.id = 'grace-feed-style';
      document.head.appendChild(style);
    }
    const theme = dark ? 'dark' : 'light';
    if (style.dataset.theme === theme) return;
    style.dataset.theme = theme;
    style.textContent = `
      :root { color-scheme: ${theme} !important; }
      html, body {
        background: ${bg} !important;
        background-color: ${bg} !important;
        margin: 0 !important;
        padding: 0 !important;
        overflow-x: clip !important;
      }
      header, [role="banner"], footer, #fbar, [role="contentinfo"] {
        display: none !important;
      }
      #grace-feed-more {
        display: flex !important;
        align-items: center !important;
        justify-content: center !important;
        width: calc(100vw - 32px) !important;
        margin: 14px auto 28px !important;
        padding: 13px 16px !important;
        border-radius: 999px !important;
        border: 1px solid ${buttonBorder} !important;
        background: ${buttonBg} !important;
        color: ${buttonText} !important;
        font-family: Roboto, system-ui, sans-serif !important;
        font-size: 14px !important;
        font-weight: 500 !important;
        box-sizing: border-box !important;
        cursor: pointer !important;
      }
    `;
  };

  const findFeed = () => {
    const cards = Array.from(document.querySelectorAll('[data-tweed-card]'));
    const firstCard = cards.find(card => window.getComputedStyle(card).display !== 'none');
    if (firstCard?.parentElement) return { firstCard, feedList: firstCard.parentElement };

    const images = Array.from(document.querySelectorAll('img')).filter(image => {
      const rect = image.getBoundingClientRect();
      return rect.width > 150 && rect.height > 80;
    });
    if (images.length === 0) return null;

    let node = images[0];
    while (node.parentElement && node.parentElement !== document.body) {
      const tallSiblings = Array.from(node.parentElement.children)
        .filter(child => child.getBoundingClientRect().height > 150);
      if (tallSiblings.length >= 3) break;
      node = node.parentElement;
    }
    return { firstCard: node, feedList: node.parentElement };
  };

  const hide = element => {
    if (window.getComputedStyle(element).display !== 'none') {
      element.style.setProperty('display', 'none', 'important');
    }
  };

  const cleanup = () => {
    try {
      ensureStyle();
      document.querySelectorAll('footer, #fbar, [role="contentinfo"]').forEach(hide);

      const found = findFeed();
      if (!found) return;
      const { firstCard, feedList } = found;

      let ancestor = feedList.parentElement;
      while (ancestor && ancestor !== document.documentElement) {
        ancestor.style.setProperty('padding-top', '0px', 'important');
        ancestor.style.setProperty('margin-top', '0px', 'important');
        ancestor.style.setProperty('min-height', '0px', 'important');
        ancestor = ancestor.parentElement;
      }

      let previous = firstCard.previousElementSibling;
      while (previous) {
        hide(previous);
        previous = previous.previousElementSibling;
      }

      const cutoff = firstCard.getBoundingClientRect().top + window.scrollY - 4;
      document.querySelectorAll('body *').forEach(element => {
        if (element.tagName === 'STYLE' || element.tagName === 'SCRIPT' || element.tagName === 'LINK') return;
        if (element.contains(firstCard) || element.contains(feedList)) return;
        if (element.closest('[data-tweed-card]')) return;
        const rect = element.getBoundingClientRect();
        if (rect.height > 0 && rect.bottom + window.scrollY <= cutoff) hide(element);
      });

      if (!document.getElementById('grace-feed-more')) {
        const visibleCards = Array.from(feedList.children).filter(child =>
          child.id !== 'grace-feed-more' &&
          window.getComputedStyle(child).display !== 'none' &&
          child.getBoundingClientRect().height > 80
        ).length;
        if (visibleCards >= 2) {
          const button = document.createElement('button');
          button.id = 'grace-feed-more';
          button.type = 'button';
          button.textContent = loadMoreLabel;
          button.addEventListener('click', () => {
            button.textContent = loadMoreLabel;
            window.scrollTo(0, 0);
            window.setTimeout(() => window.location.reload(), 40);
          });
          feedList.appendChild(button);
        }
      }
    } catch (_) {
      // A changed Google page must never break the feed itself.
    }
  };

  window.__graceFeedCleanup = cleanup;
  cleanup();

  if (!window.__graceFeedObserver && document.body) {
    let timer;
    const schedule = () => {
      window.clearTimeout(timer);
      timer = window.setTimeout(cleanup, 80);
    };
    window.__graceFeedObserver = new MutationObserver(schedule);
    window.__graceFeedObserver.observe(document.body, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['style', 'class']
    });
    window.addEventListener('scroll', schedule, { passive: true });
  }
})();
