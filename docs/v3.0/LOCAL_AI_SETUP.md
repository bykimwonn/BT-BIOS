# Local AI setup — optional guided candidate

## Status

This is a **candidate for review, not a verified default**. No model has been downloaded by this change, and no model load or inference has been verified on the target phone. Offline deterministic rules remain available without AI.

## Candidate bundle

The app's **On-device AI → Guided CPU candidate** uses the LiteRT Community Mobile Actions fine-tune:

- Model page: https://huggingface.co/litert-community/functiongemma-mobile-actions_q8_ekv1024.litertlm
- File: `mobile-actions_q8_ekv1024.litertlm`
- Download URL: https://huggingface.co/litert-community/functiongemma-mobile-actions_q8_ekv1024.litertlm/resolve/main/mobile-actions_q8_ekv1024.litertlm
- Publisher-reported size: **284,426,240 bytes**
- Publisher-reported LFS/SHA-256: `92109695f911d1872fa8ae07c1e3ff0ed70f2c3d1690d410ec6db8587c2ab409`
- Format described by the publisher: Q8 LiteRT/LiteRT-LM bundle with a 1024-token embedding KV length
- Intended use described by the publisher: mobile actions and function calling
- Licence metadata: Gemma. Review the actual terms at https://ai.google.dev/gemma/terms before use.

The hash above is publisher metadata, not a substitute for checking the downloaded bytes. The app requires HTTPS on port 443, an exact allowlisted Hugging Face host on every redirect, and an exact SHA-256 match before it makes the model loadable. A failed or partial download is not installed. The allowlist covers Hugging Face's documented Hub, regional LFS CDN, and Xet endpoints; it does not accept arbitrary subdomains. If a future endpoint is rejected, the error includes the hostname so it can be reviewed against the current Hugging Face proxy/firewall documentation before adding an exact entry.

## Guided steps in the app

1. Open **On-device AI**.
2. Open **Review model page and licence** and read the model card and licence.
3. Check **I reviewed the model page and licence**.
4. Tap **Download recommended CPU model & verify**. Nothing downloads before this explicit action.
5. After a successful download, choose **Load on CPU** for the installed model.
6. Run a small review-only prompt. Do not allow AI output to confirm a transaction or commitment.

The candidate is specialized for mobile-action calls. It is not automatically suitable for general chat, financial JSON extraction, or unattended automation. Test its output and keep deterministic review in the path.

## Manual alternative

Use **Advanced → manual model setup** only for a bundle whose provenance, licence, file URL, and SHA-256 you have reviewed. The manual download button stays disabled until a URL and a 64-character SHA-256 are present. GPU remains an explicit advanced test and may fall back to CPU.

## Device gate before enabling AI

Record the phone ABI, available memory, model-load result, CPU inference result, output-validation result, and memory/battery impact. The app declares LiteRT-LM **0.19.1**; the publisher model card does not by itself prove compatibility with that runtime or with the target Helio G81 phone. If any check fails, keep the NoOp/offline fallback active and record the failure.

Do not use a third-party conversion as the default merely because it is smaller or easier to download. Evaluate its runtime compatibility, provenance, licence, and checksum independently.
