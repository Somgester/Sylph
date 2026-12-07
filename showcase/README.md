# Sylph website

React showcase for the Sylph editor. From the repository root, with Node.js
22.12 or later (or Node.js 20.19 or later on the 20.x line):

```sh
npm --prefix showcase ci
npm --prefix showcase run dev
```

Open the local URL printed by Vite. The editor, Work Mode, and terminal
examples run in the browser.

To build for a static host:

```sh
npm --prefix showcase run build
```

Publish the contents of `showcase/dist/`, including the generated
`THIRD-PARTY-LICENSES.md`. React and the Font Awesome JavaScript libraries
include their MIT notices there. The GitHub icon is from Font Awesome Free
by Fonticons, Inc. and is licensed under CC BY 4.0. The build uses relative
asset paths so it can be deployed under the Sylph project path on GitHub Pages.

For GitHub Pages, set **Settings → Pages → Source** to **GitHub Actions**.
The **Publish showcase to GitHub Pages** workflow builds and deploys changes
under `showcase/` pushed to `main`. You can also run it manually from
**Actions** on `main`. The deployment job shows the published site URL.
