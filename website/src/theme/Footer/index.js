import React from 'react';
import Footer from '@theme-original/Footer';

// The docs footer, closed by the same wordmark as the hand-built pages (see
// .bigmark in src/css/custom.css).
export default function FooterWithWordmark(props) {
  return (
    <>
      <Footer {...props} />
      <div className="bigmark" data-board="4" aria-hidden="true">
        ST<span className="mark-slash">/</span>ORM
      </div>
    </>
  );
}
