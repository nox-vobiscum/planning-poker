// Language switch of the information pages: swaps the visible article with the prepared other language.
(() => {
  'use strict';
  const article = document.querySelector('.info-article');
  const other = document.getElementById('infoOtherLanguage');
  if (!article || !other) return;
  window.PPUI.subscribe(({ language }) => {
    if (other.lang !== language) return;
    const previous = document.createDocumentFragment();
    previous.append(...article.childNodes);
    article.append(other.content);
    other.content.append(previous);
    [article.lang, other.lang] = [other.lang, article.lang];
    // The link target of the address was replaced together with the text.
    if (location.hash) document.getElementById(location.hash.slice(1))?.scrollIntoView();
  });
})();
