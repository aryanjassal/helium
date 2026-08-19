import type { HeliumAndroidBridge, HeliumReaderBridge } from "./types";

import { parseCoverForAndroid, parseCoverFromUrl } from "./cover";
import { parseMetadata, parseMetadataForAndroid, parseMetadataFromUrl } from "./metadata";
import {
  closeBook,
  nextPage,
  openBook,
  previousPage,
  resizeReader,
  showDiagnosticPattern,
} from "./reader";

declare global {
  interface Window {
    HeliumAndroid?: HeliumAndroidBridge;
    HeliumReader?: HeliumReaderBridge;
    HeliumEpub: {
      parseMetadata: typeof parseMetadata;
      parseMetadataFromUrl: typeof parseMetadataFromUrl;
      parseMetadataForAndroid: typeof parseMetadataForAndroid;
      parseCoverFromUrl: typeof parseCoverFromUrl;
      parseCoverForAndroid: typeof parseCoverForAndroid;
      openBook: typeof openBook;
      nextPage: typeof nextPage;
      previousPage: typeof previousPage;
      resizeReader: typeof resizeReader;
      showDiagnosticPattern: typeof showDiagnosticPattern;
      closeBook: typeof closeBook;
    };
  }
}

window.HeliumEpub = {
  parseMetadata,
  parseMetadataFromUrl,
  parseMetadataForAndroid,
  parseCoverFromUrl,
  parseCoverForAndroid,
  openBook,
  nextPage,
  previousPage,
  resizeReader,
  showDiagnosticPattern,
  closeBook,
};

window.dispatchEvent(new CustomEvent("helium-epub-ready"));
window.HeliumAndroid?.onReady();
