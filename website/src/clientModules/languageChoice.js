/**
 * One Kotlin/Java choice for the whole site.
 *
 * The choice is kept under the key the documentation's Kotlin/Java tabs use (Tabs with groupId="language"), so
 * a switch in a page header and the tabs follow each other. `?lang=java` or `?lang=kotlin` in a link sets it.
 * Kotlin is shown until a visitor chooses; nothing guesses the choice.
 *
 * A switch is any element with `data-lang-switch` that holds buttons with `data-lang`. Content written for one
 * language carries the class `only-kotlin` or `only-java`; the root element's `data-lang` attribute shows one and
 * hides the other (src/css/custom.css). The landing page wires its own switch, which also replays its examples.
 */
import ExecutionEnvironment from '@docusaurus/ExecutionEnvironment';

const KEY = 'docusaurus.tab.language';
const LANGUAGES = ['kotlin', 'java'];

const known = (value) => (LANGUAGES.includes(value) ? value : null);

function stored() {
  try {
    return known(window.localStorage.getItem(KEY));
  } catch (e) {
    return null;   // Storage is unavailable: the page shows Kotlin.
  }
}

/** Stores the choice and tells the documentation's tabs, which listen for storage events, on this page too. */
function store(language) {
  let oldValue = null;
  try {
    oldValue = window.localStorage.getItem(KEY);
    if (oldValue === language) {
      return;
    }
    window.localStorage.setItem(KEY, language);
  } catch (e) {
    return;   // The choice lasts for this page.
  }
  const event = document.createEvent('StorageEvent');
  event.initStorageEvent('storage', false, false, KEY, oldValue, language, window.location.href, window.localStorage);
  window.dispatchEvent(event);
}

/**
 * Shows the page in the chosen language. The state lives on the root element, which no page re-renders, so a
 * switch that React renders again, as the docs' navigation bar does, shows it as well: custom.css draws the pressed
 * button and the request to choose from `data-lang` and `data-lang-chosen`.
 */
function show() {
  const chosen = stored();
  const language = chosen ?? 'kotlin';
  const root = document.documentElement;
  root.dataset.lang = language;
  if (chosen === null) {
    delete root.dataset.langChosen;
  } else {
    root.dataset.langChosen = 'true';
  }
  document.querySelectorAll('[data-lang-switch] [data-lang]').forEach((button) => {
    button.setAttribute('aria-pressed', button.dataset.lang === language ? 'true' : 'false');
  });
}

if (ExecutionEnvironment.canUseDOM) {
  // One listener for every switch, including those a page renders later, such as the copy in the docs' mobile menu.
  document.addEventListener('click', (event) => {
    const button = event.target.closest('[data-lang-switch] [data-lang]');
    if (!button) {
      return;
    }
    // Pressing the language that is already shown is a choice too.
    store(button.dataset.lang);
    show();
  });
  // The request to choose hangs below the header. It shows at the top of a page only, so that it does not
  // cover the text once the visitor reads on.
  const onScroll = () => {
    document.documentElement.toggleAttribute('data-scrolled', window.scrollY > 24);
  };
  window.addEventListener('scroll', onScroll, {passive: true});
  onScroll();
  // A tab chosen in the documentation changes the choice as well.
  window.addEventListener('storage', (event) => {
    if (event.key === KEY) {
      show();
    }
  });
}

export function onRouteDidUpdate() {
  if (!ExecutionEnvironment.canUseDOM) {
    return;
  }
  const asked = known(new URLSearchParams(window.location.search).get('lang'));
  if (asked) {
    store(asked);
  }
  show();
}
