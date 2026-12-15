import React from 'react';
import Link from '@docusaurus/Link';
import useBaseUrl from '@docusaurus/useBaseUrl';
import {useThemeConfig} from '@docusaurus/theme-common';

// The navbar brand of the docs pages: the logo, then the wordmark with its
// slash in the accent, the way the hand-built pages set it. The image and the
// text come from the navbar settings in docusaurus.config.ts.
export default function Logo({imageClassName, titleClassName, ...linkProps}) {
  const {
    navbar: {title, logo},
  } = useThemeConfig();
  const home = useBaseUrl('/');
  const image = useBaseUrl(logo.src);
  const [before, ...after] = title.split('/');
  return (
    <Link to={home} {...linkProps}>
      <div className={imageClassName}>
        <img src={image} alt={logo.alt} />
      </div>
      <b className={titleClassName}>
        {before}
        {after.length > 0 && <span className="mark-slash">/</span>}
        {after.join('/')}
      </b>
    </Link>
  );
}
