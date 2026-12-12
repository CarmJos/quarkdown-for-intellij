# Writing a Quarkdown manuscript in IntelliJ

[中文](authoring_zh.md) · [Project overview](../README.md)

## Try a two-file manuscript

In an open project, choose **File → New → Quarkdown Project** to start a thesis, résumé, book, slide deck or documentation site. The wizard creates a new folder inside the selected directory. To try a smaller example, save these two files in the same directory.

`main.qd`

```quarkdown
.docname {City Notes}
.doctype {paged}

# A day by the river

Start at .ref {pier}.

.include {walk.qd}
```

`walk.qd`

```quarkdown
## At the pier {#pier}

- [x] Buy a ticket
- [ ] Board the ferry

The boat leaves at six.
```

Open `walk.qd` and right-click **Quarkdown → Open Quarkdown Book**. Once indexing finishes, look for `main.qd` above the outline. Search for `pier` and press Enter to jump to its heading. Start the Quarkdown preview to see the title, cross-reference and checklist together.

- **Main document**. Automatic detection follows static `.include` and `.includeall` paths. When several books share a chapter, choose a root above the outline or open the desired file and choose **Quarkdown → Main Document → Set This File as Main Document**. The choice applies to that document and its included chapters. Select **Use the Active Editor File** to work file by file. A path entered in the preview toolbar takes precedence until you clear it.
- **Outline**. Double-click a heading, figure, table, code block or equation to open it. Drag sibling sections in the same file or use the arrow buttons to move a section with its children. The outline includes linked subdocuments. Each subdocument has its own word count and labels.
- **Split and combine**. Place the caret on a heading and choose **Extract Section to File**. Enter a new relative path such as `chapters/pier.qd`. The editor leaves an `.include` in its place. On a standalone `.include` with no extra arguments, **Inline Included Chapter** brings the text back and keeps the original file. Both actions update recognized relative paths and support Undo. Check any paths assembled at runtime.
- **Statistics**. Review word counts and estimated reading times by file and section. The estimate counts CJK characters and other words separately, omitting code, equations and link destinations. Daily progress measures net changes since the first time the tool window saw this book today. Deletions and Undo count too. The goal and counts stay in your local workspace.

## Edit the text

Shortcuts below use the default Windows keymap. You can also look up commands in Find Action.

| Task | How to do it |
| --- | --- |
| Edit a list | Press Enter to continue with an unchecked task or the next marker. Press Enter on an empty item to exit. Tab and Shift+Tab move an item and its children. Delete Line updates the remaining peer numbers. |
| Edit a function | Press Alt+Enter on `.multiply {6} {3}` to split or join arguments. Once the language server supplies the signature, you can name arguments, restore positional arguments where their order is safe, or insert required arguments. |
| Reuse text | Select prose to extract a variable or wrap the selection in a function. Replacing all occurrences affects eligible matches in the current file. |
| Insert a template | Type an abbreviation and press Tab. Press Tab again to move between fields. Customize snippets in the IDE's Live Templates settings. |
| Reformat | Press Ctrl+Alt+L on the whole file or a selection. Compare before and after under **Settings → Languages & Frameworks → Quarkdown → Formatting**. Spacing between CJK text and Latin letters or numbers is opt-in. Protect a region with `<!-- @formatter:off -->` and `<!-- @formatter:on -->`. |
| Focus on a paragraph | Choose **Enter Writing Focus** from the Quarkdown menu. Surrounding text fades and the caret line stays near the center when space allows. Selecting text temporarily restores contrast. Exit from the same menu. |

Templates include `qdvar`, `qdcall`, `qdsection`, `qdref`, `qdinclude`, `qdrow`, `qdcolumn`, `qdcolumns`, `qdimage`, `qdtable`, `qdrows` and `qdeq`.

### Tables and spreadsheets

Paste a rectangular selection of at least two rows and two columns on a blank line in the text. You can also drop a single CSV or TSV file or choose **Import Spreadsheet Data** in the editor's insert menu. Files can be up to 2 MiB, encoded as UTF-8 or UTF-16 with a byte order mark. Imports are limited to 10,000 rows, 256 columns and 100,000 cells.

Choose whether the first row is a header and whether to align numeric columns to the right. Select a pipe table, `.tablebyrows`, the table editor or plain text. Right-click in the table editor to sort or transpose. Select a starting cell and press Ctrl+V to paste a range. Ctrl+C copies the selection. The toolbar copy button copies the full table as TSV.

### References, citations and assets

- Type `.ref {` to complete an existing ID. **Insert Cross-Reference** also lets you filter by type and chapter, search the text and preview the target. For an unlabelled target, review the suggested ID before inserting both the label and the reference.
- Add `.bibliography {library.bib}` to the book, then type `.cite {` or choose **Insert Citation**. Search by key, author, title, year or DOI. Hover over a key to see the entry and Ctrl+click to open it. Use Ctrl+Space if completion does not appear automatically.
- In **Checks**, filter by issue, severity or file. Look for include cycles, missing files, broken references, duplicate labels, heading gaps and unfinished work. Select a finding to jump to it or apply an available fix. Resolve include cycles before previewing or building.
- In **Resources**, preview images, locate uses, copy paths, insert assets or relink files. Paths beginning with `@/` point to `public/` beside the main document. Check dynamic uses before removing assets flagged by static analysis.

## Preview, layout and builds

1. Open **Tools → Check Quarkdown Environment** to check the CLI, Java, LSP4IJ, embedded preview and browser for PDF export. A compatible LSP4IJ plugin is required. Compilation and the language server also need a working Quarkdown installation.
2. Start the embedded preview and enable **Sync** when needed. It follows the caret and scrolling. Double-click an element to jump back to source. Plain paragraphs use the nearest preceding structural element. With watching and auto-save enabled, edits to included chapters also refresh the preview.
3. Open **Slides** in a `.doctype {slides}` document. Search by page number or text. Thumbnails illustrate the structure using headings, page breaks and the theme. Use the compiled preview to check the final layout. Turn on Sync to follow slide navigation.
4. Right-click **Formula Previews** to copy TeX and toggle previews. Hover previews start enabled. In-editor rendering is opt-in. Move the caret into a formula to edit its source. Without JCEF you can still edit TeX and preview the document in an external browser.
5. **Theme and Page Setup** applies changes to the main document. Adjust the theme, paper size, margins, fonts, header and footer. Edit complex custom rules directly in the source.
6. Use **Save Build Configuration** to create separate HTML and PDF profiles. Paths are relative to the project. An explicit output directory takes precedence over `-o`. Inherit project arguments or specify your own. PDF requires a complete page, so remove `--nowrap` before exporting. Run the saved configuration again from the IDE and follow linked compiler messages to source.
