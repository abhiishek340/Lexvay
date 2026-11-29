-- Text a person cannot see (SEC-11, D-824). PDF text extraction returns every glyph the file draws, including glyphs that
-- are invisible (render mode 3), painted in the colour of the page, set under 4 pt, or placed outside the page. A quote that
-- is verified against stored text (product rule 2) is therefore not proof that anyone can read it. At ingest each such run of
-- characters is recorded as a half-open range of the page's stored text; the evidence matcher downgrades a quote that touches
-- one (rule 4) and the viewer says so in words. DOCX, TXT and HTML have no detection and no rows.
-- Offsets are page-relative, as evidence_span's are. A row records how the page was read and is never changed (rule 5); a
-- page read again by a retried ingest adds nothing. The unique key serves the one read, all spans of a page.

CREATE TABLE document_page_hidden_span (
  id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id         uuid NOT NULL REFERENCES tenant(id),
  document_page_id  uuid NOT NULL REFERENCES document_page(id),
  char_start        integer NOT NULL CHECK (char_start >= 0),
  char_end          integer NOT NULL,
  reason            text NOT NULL CHECK (reason IN ('INVISIBLE_RENDER_MODE', 'TRANSPARENT', 'BACKGROUND_COLOUR', 'COVERED_BY_FILL',
                                                    'TINY_FONT', 'OUTSIDE_CROP_BOX')),
  created_at        timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT document_page_hidden_span_range CHECK (char_end > char_start),
  UNIQUE (document_page_id, char_start, char_end, reason)
);

-- Same row-level security as every tenant table (V002).
ALTER TABLE document_page_hidden_span ENABLE ROW LEVEL SECURITY;
ALTER TABLE document_page_hidden_span FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON document_page_hidden_span
  USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant());

-- Product rule 5: a span is never changed or removed.
CREATE TRIGGER document_page_hidden_span_immutable BEFORE UPDATE OR DELETE ON document_page_hidden_span
  FOR EACH ROW EXECUTE FUNCTION forbid_change();
