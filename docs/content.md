# Reading and drawing

How the app reads documents and images, and how it draws replies and PDFs. All of this is its own code, for two reasons: a library would run next to
the API keys, and everything here can come from a stranger, so the limits have to be clear.

- [Limits](#limits)
- [Images](#images)
- [Documents](#documents)
- [Markdown](#markdown)
- [Formulas](#formulas)
- [PDF export](#pdf-export)

## Limits

| What | Limit | Where |
| --- | --- | --- |
| Images per message | 8 | `ChatViewModel` |
| Size of an image | 2048 pixels on the longer side, about 1.5 MB | `PictureReader` |
| Images per chat | 40 MB | `Composer` |
| Size of a file | 50 MB | `DocumentReader` |
| Text of a document | 2,000,000 characters | `DocumentReader` |
| Unpacked content of an Office file | 80 MB | `OfficeReader` |
| Pages sent as images | 20 | `PdfReader` |
| Depth of quotes and lists | 10 | `BlockParser` |
| Length of a link | 2,000 characters | `SpanParser` |
| Length of a formula | 5,000 characters, 100 lines | `FormulaFinder` |
| Depth of a formula | 24 | `FormulaParser` |
| Steps of a web search per reply | 200 | `ChatSession` |

Beyond a limit, text is shown as it is. The tests check that hostile text takes neither long nor too much memory.

## Images

`PictureReader` is the only way to a `Picture`. It decodes the image, makes it smaller, paints it on a white background and writes a new JPEG. Nothing
that is hidden in the file survives that. If the result is too large, it tries lower qualities. Pages of a PDF take the same last step
(`pictureOf`).

Files must come as `content://`. Otherwise another app could name a file of Tacet itself.

## Documents

The app looks at the first bytes and not at the name:

| Starts with | Read as |
| --- | --- |
| `%PDF-` | PDF, with Android's `PdfRenderer` |
| `PK` | An archive: Word, Excel, PowerPoint or OpenDocument |
| Anything else | Text in UTF-8, UTF-16 or Windows-1252, if it looks like text |

The file is copied into memory (`memfd`) and never onto the storage. The model gets text only:

- **PDF:** the text of every page after `[Page 1]` and so on. When there are fewer than 20 letters per page on average, it is a scan, and the pages become
  images.
- **Word, OpenDocument:** headings with `#`, lists with `-`, tables as rows with `|`.
- **Excel:** every sheet with its values. Dates are recognized by the format of their cells.
- **PowerPoint:** the text of every slide.

The XML is read piece by piece and only from the parts of the archive that are needed. Comments, tracked changes and formulas in cells are not part of the
result.

`Document.tokens` guesses the number of tokens: about four letters make one, and letters outside of ASCII need more. That is enough to warn about a
document that a model cannot read.

## Markdown

`parseMarkdown` turns text into `Block`s, and `SpanParser` turns the text inside into `Span`s. It covers CommonMark with tables, checkboxes and
strikethrough, and is more forgiving where models are sloppy. It leaves out HTML, indented code and links that are defined elsewhere. What is not valid
Markdown stays as text, so nothing gets lost.

- Images are shown by their description. They are never loaded.
- Links need a complete web address, which is turned into plain ASCII, so that a letter from another alphabet cannot imitate a known address.
- Blocks are immutable. While a reply grows, Compose draws only those again that have changed.

## Formulas

Formulas are LaTeX between `$…$`, `$$…$$`, `\(…\)`, `\[…\]`, or in environments such as `align`. `FormulaFinder` tells a formula from an amount of money.

1. `FormulaParser` reads the LaTeX that models write. It never fails: an unknown command is shown by its name, and a missing bracket ends with the text, which
   is normal while a reply still arrives.
2. `FormulaLayout` places the parts after the rules of TeX. It works with the measurements of letters and knows nothing about Android, so it can be tested
   on a computer.
3. `FormulaDrawing` draws the result with the fonts of the phone.

A long formula inside a sentence is cut after signs such as `=` and `+` and goes on in the next line. Copying gives back the original LaTeX.

## PDF export

`PdfPrinter` uses the same Compose functions as the screen, in light colours and laid out as wide as an A4 page.

- `LocalPaper` tells these functions that they are being printed. Buttons are left out, and what would scroll sideways becomes smaller.
- Each text reports where its lines are. `PageBreaks` finds the last place before the end of a page that cuts through no line and, if possible, through no
  table row, picture or formula.
- A long reply is laid out in portions of 60 blocks, so that no part gets too tall.
- The addresses of links and sources are listed at the end of each reply, because nobody can tap on paper.
