# Lyfra website

A self-contained static site: open `index.html`, or serve this folder from any static host.

- **Private until launch.** Nothing here is hosted anywhere yet.
- **Settings:** `site.json` holds the GitHub repo, whether it's public (`repo_public`; while false, every GitHub link is hidden and left empty), and the site's address.
- **Rebuild:** `python3 tools/build-site.py` (feature pages, cards, links, sitemap, robots, 404), `python3 tools/build-pdf.py` and `python3 tools/build-install-pdf.py` (PDFs into `downloads/`).
- **Hosting: GitHub Pages** for the lyfra-ai organization (free): the site is the public repo `lyfra-ai/lyfra-ai.github.io`, served at https://lyfra-ai.github.io/. On the free plan that repo must be public, so it is created only at launch. Then, and only then: `tools/deploy-website.sh --launch path/to/lyfra-x.y.z.apk`. It copies the APK in as `downloads/lyfra-latest.apk` with `SHA256SUMS.txt`, leaves out `site.json` and this README, checks for the owner's name and pushes the built site to that repo. Run it again for each new public version. The APK is never committed to the code repo.
- **Own domain later:** set it under the Pages repo's Settings → Pages, set `url` in `site.json`, rebuild and deploy.
- Screenshots must never show anything real about the owner (see `tools/build-site.py`).
