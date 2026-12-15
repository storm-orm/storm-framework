import React, {useEffect, useRef} from 'react';
import {stormFieldHtml, useStormField} from '@site/src/components/storm/stormField';
import {GH} from '@site/src/components/tutorial/tutorialTheme';

// The page for an address that does not exist: the storm field behind a plain
// statement, the address that was asked for, and the places worth going next.
// The address is filled in after mounting, because the prerendered file is the
// same for every missing page.
const BODY = `
<div class="wrap">
  <h1>Nothing at this address.</h1>
  <p>The page may have moved, or the link that brought you here is out of date.</p>
  <p class="notfound__path"></p>
  <div class="notfound__links">
    <a href="/docs/">Documentation</a>
    <a href="/quickstart">Quickstart</a>
    <a href="/tutorials/">Tutorials</a>
    <a href="${GH}/issues/new" target="_blank" rel="noopener">Report the broken link</a>
  </div>
</div>
${stormFieldHtml('notfound', {low: 150, inset: 70})}`;

export default function NotFoundContent() {
  const main = useRef(null);
  useEffect(() => {
    main.current.querySelector('.notfound__path').textContent = window.location.pathname;
  }, []);
  useStormField();
  return <main ref={main} className="notfound" dangerouslySetInnerHTML={{__html: BODY}} />;
}
