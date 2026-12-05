import React, { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome';
import { faGithub } from '@fortawesome/free-brands-svg-icons';
import './styles.css';

const installerUrl = 'https://github.com/Somgester/Sylph/releases/latest/download/install.sh';
const tabs = [
  { id: 'editor', label: 'Editor' },
  { id: 'work', label: 'Work Mode' },
  { id: 'terminal', label: 'Terminal' },
];

function EditorExample() {
  return (
    <>
              <p className="editor-label">Main.java</p>
              <pre><code><span className="keyword">public class</span> <span className="type">Main</span> {'{'}{"\n"}
                {"  "}<span className="keyword">public static void</span> <span className="function">main</span>(String[] args) {'{'}{"\n"}
                {"    "}<span className="keyword">int</span> minutes = <span className="number">25</span>;{"\n"}
                {"    "}<span className="keyword">int</span> seconds = minutes * <span className="number">60</span>;{"\n"}
                {"    "}System.out.println(seconds);{"\n"}
                {"  "}{'}'}{"\n"}
{'}'}</code></pre>
              <p className="panel-note">A focused editor with tabs, syntax colors, and a workspace sidebar.</p>
    </>
  );
}

const sample = [
  ['int minutes = 25;', 'Start with a focus session that lasts 25 minutes.'],
  ['int seconds = minutes * 60;', 'There are 60 seconds in a minute, so 25 minutes is 1,500 seconds.'],
  ['System.out.println(seconds);', 'Print the result to the terminal.'],
];

function WorkExample({ active }) {
  const [count, setCount] = useState(0);
  const [running, setRunning] = useState(false);
  const [selected, setSelected] = useState(null);
  const playing = running && count < sample.length;
  useEffect(() => {
    if (!active || !playing) return;
    const timer = setTimeout(() => setCount(count + 1), 550);
    return () => clearTimeout(timer);
  }, [active, count, playing]);

  function toggle() {
    if (playing) {
      setRunning(false);
      return;
    }
    setSelected(null);
    if (count === 0 || count === sample.length) setCount(1);
    setRunning(true);
  }

  const playLabel = playing ? 'Pause' : ['Play example', 'Resume', 'Resume', 'Replay example'][count];
  return (
    <>
      <p className="editor-label">Work Mode / example</p>
      <p className="panel-note">Play the sample and select any line to see its explanation.</p>
      <button className="mini-button" onClick={toggle}>{playLabel}</button>
      <ol className="reveal">
        {sample.slice(0, count).map(([code], index) => (
          <li key={code}>
            <button aria-pressed={index === selected} onClick={() => {
              setSelected(index === selected ? null : index);
              setRunning(false);
            }}><code>{code}</code></button>
          </li>
        ))}
      </ol>
      {selected !== null && <p key={selected} className="thought" role="status">{sample[selected][1]}</p>}
    </>
  );
}

function TerminalExample() {
  const [ran, setRan] = useState(false);
  return (
    <>
      <p className="editor-label">Terminal / sample session</p>
      <pre><code><span className="type">~/sandbox $</span> java Main.java</code></pre>
      <button className="mini-button" onClick={() => setRan(!ran)}>{ran ? 'Reset terminal' : 'Run example'}</button>
      <p className="terminal-result" role="status">{ran && <span className="number">1500</span>}</p>
      <p className="panel-note">Open a shell in your project folder or use Herdr CLI to return to supported agent sessions.</p>
    </>
  );
}

function Demo() {
  const [active, setActive] = useState(0);
  const tabList = useRef(null);
  function handleKey(event) {
    const next = {
      ArrowLeft: (active + tabs.length - 1) % tabs.length,
      ArrowRight: (active + 1) % tabs.length,
      Home: 0,
      End: tabs.length - 1,
    }[event.key];
    if (typeof next !== 'number') return;
    event.preventDefault();
    setActive(next);
    tabList.current.children[next].focus();
  }

  const panels = [<EditorExample />, <WorkExample active={active === 1} />, <TerminalExample />];
  return (
    <>
      <div className="tabs" role="tablist" aria-label="Explore Sylph" ref={tabList} onKeyDown={handleKey}>
        {tabs.map(({ id, label }, index) => (
          <button key={id} id={`tab-${id}`} role="tab" aria-controls={`panel-${id}`}
            aria-selected={active === index} tabIndex={active === index ? 0 : -1}
            onClick={() => setActive(index)}>{label}</button>
        ))}
      </div>
      {tabs.map(({ id }, index) => (
        <div key={id} role="tabpanel" id={`panel-${id}`} aria-labelledby={`tab-${id}`}
          hidden={active !== index} tabIndex={0}>{panels[index]}</div>
      ))}
    </>
  );
}

function InstallCommand() {
  const command = useRef(null);
  const reset = useRef(null);
  const [copyState, setCopyState] = useState('ready');
  const [installHooks, setInstallHooks] = useState(false);
  const hookOption = installHooks ? '' : ' --skip-agent-hooks';

  useEffect(() => () => clearTimeout(reset.current), []);

  async function copy() {
    clearTimeout(reset.current);
    setCopyState('copying');
    try {
      await navigator.clipboard.writeText(command.current.textContent);
      setCopyState('copied');
      reset.current = setTimeout(() => setCopyState('ready'), 2400);
    } catch {
      const range = document.createRange();
      range.selectNodeContents(command.current);
      const selection = window.getSelection();
      selection.removeAllRanges();
      selection.addRange(range);
      setCopyState('selected');
    }
  }

  const label = {
    ready: 'Copy command',
    copying: 'Copying…',
    copied: 'Copied',
    selected: 'Copy selection',
  }[copyState];

  return (
    <div className="installer">
      <div className="install-options">
        <label>
          <input type="checkbox" checked={installHooks} disabled={copyState === 'copying'}
            aria-describedby="agent-hooks-note" onChange={(event) => {
              clearTimeout(reset.current);
              setCopyState('ready');
              setInstallHooks(event.target.checked);
            }} />
          Set up agent session restore
        </label>
        <p id="agent-hooks-note">This can change settings for installed Kiro, Codex, or Claude Code.
          Leave it unchecked to skip agent hooks.</p>
      </div>
      <figure className="install-command">
        <figcaption className="command-bar">
          <span className="command-heading"><span aria-hidden="true">$</span> Linux terminal</span>
          <button type="button" className="copy-command" data-state={copyState} onClick={copy}
            disabled={copyState === 'copying'}>
            <span aria-hidden="true" className="copy-icon">{copyState === 'copied' ? '✓' : ''}</span>
            <span aria-live="polite">{label}</span>
          </button>
        </figcaption>
        <pre className="command-body"><code ref={command}><span className="command-verb">curl</span>{' '}
          <span className="command-flags">-fsSL</span>{' '}<span className="command-url">{installerUrl}</span>
          {' '}<span className="command-flags">-o</span>{' sylph-install.sh '}
          <span className="command-flags">&&</span>{' '}<span className="command-verb">bash</span>
          {' sylph-install.sh'}{hookOption}</code></pre>
      </figure>
    </div>
  );
}

function useShowcaseMotion() {
  const cursor = useRef(null);

  useEffect(() => {
    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)');
    const finePointer = window.matchMedia('(pointer: fine)');
    const elements = [...document.querySelectorAll('[data-reveal]')];
    const observer = typeof IntersectionObserver === 'function' ? new IntersectionObserver((entries) => {
      for (const { target, isIntersecting } of entries) {
        if (isIntersecting) {
          target.classList.remove('awaiting-reveal');
          observer.unobserve(target);
        }
      }
    }, { threshold: 0.12 }) : null;

    let frame = 0;
    const glow = cursor.current;
    function move(event) {
      if (reduced.matches || !finePointer.matches || event.pointerType === 'touch') return;
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => {
        glow.style.translate = `${event.clientX}px ${event.clientY}px`;
        glow.dataset.visible = 'true';
      });
    }
    function hide() {
      cancelAnimationFrame(frame);
      glow.removeAttribute('data-visible');
    }
    function updateMotion() {
      hide();
      observer?.disconnect();
      for (const element of elements) {
        const belowFold = element.getBoundingClientRect().top > window.innerHeight;
        const shouldReveal = Boolean(observer && !reduced.matches && belowFold);
        element.classList.toggle('awaiting-reveal', shouldReveal);
        if (shouldReveal) observer.observe(element);
      }
    }
    updateMotion();
    reduced.addEventListener('change', updateMotion);
    window.addEventListener('pointermove', move, { passive: true });
    document.documentElement.addEventListener('pointerleave', hide);
    window.addEventListener('blur', hide);
    return () => {
      hide();
      observer?.disconnect();
      reduced.removeEventListener('change', updateMotion);
      window.removeEventListener('pointermove', move);
      document.documentElement.removeEventListener('pointerleave', hide);
      window.removeEventListener('blur', hide);
    };
  }, []);

  return cursor;
}

function GitHubLink() {
  return (
    <a className="github" href="https://github.com/Somgester/Sylph" aria-label="Sylph on GitHub"
      title="Sylph on GitHub">
      <FontAwesomeIcon icon={faGithub} aria-hidden="true" />
    </a>
  );
}

function App() {
  const cursor = useShowcaseMotion();
  useEffect(() => {
    const section = window.location.hash.slice(1);
    if (['explore', 'features', 'install'].includes(section)) {
      document.getElementById(section)?.scrollIntoView({ behavior: 'instant' });
    }
  }, []);
  return (
    <>
  <div className="cursor-glow" ref={cursor} aria-hidden="true" />
  <header className="site-header">
    <a href="#" className="brand"><span aria-hidden="true">S</span>Sylph</a>
    <nav aria-label="Main navigation">
      <a href="#explore">Explore</a><a href="#features">Features</a><a href="#install">Install</a>
    </nav>
    <GitHubLink />
  </header>
  <main>
    <section className="hero" aria-labelledby="intro">
      <p className="eyebrow"><span></span> OPEN SOURCE DESKTOP EDITOR</p>
      <h1 id="intro">Make room for<br /><em>your best code.</em></h1>
      <p className="intro">Edit your project, pick up where you left off in the terminal, and learn what a line of code does without leaving your workspace.</p>
      <div className="actions">
        <a className="button primary" href="#install">Get Sylph for Linux</a>
        <a className="button secondary" href="#explore">Try the interactive demo</a>
      </div>
    </section>

    <section id="explore" className="playground" aria-label="Interactive Sylph preview" data-reveal>
      <div className="window">
        <div className="window-bar"><span className="lights" aria-hidden="true"><i></i><i></i><i></i></span><span>Sylph / Interactive preview</span></div>
        <div className="workspace">
          <aside aria-label="Preview workspace">
            <span className="aside-title">WORKSPACE</span>
            <strong>▾ sandbox</strong>
            <span className="file">◈ &nbsp; Main.java</span>
            <span>◈ &nbsp; README.md</span>
            <span>⌘ &nbsp; Terminal</span>
          </aside>
          <div className="editor">
            <Demo />
          </div>
        </div>
      </div>
    </section>

    <section id="features" className="features">
      <div data-reveal><p className="eyebrow">WHY SYLPH</p><h2>Stay in the flow.</h2></div>
      <div className="feature-grid">
        <article data-reveal><span className="feature-symbol" aria-hidden="true">⌘</span><h3>Work in your own tools</h3><p>Run your usual shell commands from the integrated terminal. Keep the file you’re editing close by.</p></article>
        <article data-reveal><span className="feature-symbol" aria-hidden="true">•••</span><h3>Understand the code</h3><p>Work Mode reveals code line by line. Pause and open a thought cloud when you want to know what a line does.</p></article>
        <article data-reveal><span className="feature-symbol" aria-hidden="true">◈</span><h3>Find your place</h3><p>Jump to recent files with the command palette, preview Markdown, and edit local files without an account.</p></article>
      </div>
    </section>

    <section id="install" className="install" data-reveal>
      <div><p className="eyebrow">LINUX X86-64</p><h2>Get Sylph.</h2><p>Run this in your terminal to install the latest release.</p></div>
      <InstallCommand />
      <div className="actions"><a className="button secondary" href="https://github.com/Somgester/Sylph/releases/latest">Release notes</a><a className="button secondary" href="https://github.com/Somgester/Sylph/blob/main/docs/getting-started.md">Setup guide</a></div>
    </section>
  </main>
  <footer>
    <a href="#" className="brand"><span aria-hidden="true">S</span>Sylph</a>
    {import.meta.env.PROD && (
      <a className="third-party" href="./THIRD-PARTY-LICENSES.md">Third-party licenses</a>
    )}
    <GitHubLink />
  </footer>
    </>
  );
}

createRoot(document.getElementById('root')).render(<App />);
