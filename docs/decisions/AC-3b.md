# AC-3b decisions (D-726 to D-730)

Work item AC-3b in `docs/ROADMAP.md`: the catalog reader of AC-3 (D-606 to D-615) met the University of Utah's public
clinical mental health counseling pages for the first time, under the owner's approval of live public fetches (D-720).
Evidence class: authorized real data, local run. The measurements and the structure of each source are in
`docs/real-data/AC-3b-utah-catalog.md`. Folded into `DECISIONS.md` by the orchestrator when the item merges.

**D-726 A heading with its hours over a list of courses is a group of credits, and a group read in part is not proposed.**
The department's requirements page does not say "choose" or "required" over its course lists. It writes a name and the hours
the list has to give: "<name> (3 Hours Required)", "<name> (23 Hours)", then the courses with a code and a title and no credits.
`CatalogReader` now reads such a heading as a `CHOOSE_CREDITS` group whose minimum is the hours the heading states, and the
members as listed, their credits not stated (`Member.credits` is null, so the evaluator answers UNKNOWN until a person records
them; rule 4). A heading that starts "Required" or "Core" is still a required section, and a heading of prose (a semicolon, a
colon or another bracket before the hours) is not a group. Two guards keep a part of a list from being offered as the list,
because a wrong list is worse than none: (1) a block of credits that runs to the end of its page is not proposed, since the
next page may go on and a reading is per page; (2) a block that a line which is not a heading interrupts, and whose course rows
then go on, is not proposed. The second guard was found on the real page: a course title that wraps ("Counseling" alone on a
line) looked like a heading and cut a group of three courses to one. The guard also drops a real heading that has no hours and
is followed by courses ("Counseling Approaches"), which loses a correct group rather than risk a wrong one. A person still
decides every proposal.

**D-727 Credits are read from "=", and from "hours of graduate work" and "hours for the program"; a subject written in two
words is one subject.** The pages say "Total credits = 60", "a total of 60hours of graduate work" and "Completed 60 hours for
the program", and a handbook table says "TOTAL CREDITS 60". `ProgramStatements` reads the first two forms and the equals sign as
`PROGRAM_TOTAL_CREDITS`. Reading "hours" as credit hours is an assumption about this catalog's wording; it is limited to the
two phrases above (a practicum is "hours" too, so a bare "800 hours" is never a total), and the quote is shown with every
proposal. `CODE` accepts a department written as two words ("ED PS 6051", "ED PS6010") and the code is stored without the
space ("EDPS 6051"), so one course is not two codes; the quote keeps the page's own spelling. Rejected: reading every
"N hours" as credits.

**D-728 Hours that cover the practicum and the internship together are not either one's hours, and a description is read only
from a heading.** "Completed 800 hours Practicum & Internship" was proposed as 800 practicum hours: a false fact. A number
next to "practicum" or "internship" that joins them with "&", "and" or "/" gives no fact, in either order (the handbook's
"800-clock hour supervised counseling experience (combined practicum and internship)" gave none already). The description
reader also made three false facts from table rows and the sentences after them ("EDPS 6910" given a sentence about an exam).
It now reads a description only when (a) nothing else stands on the heading's line, so a table row with a day column is not
a heading, and (b) the heading has credits or a "Description" label as proof that a course page, not a list of titles, follows.
A line that only says "Description" within six lines of the heading starts the paragraph, which is how the catalog's course pages
are laid out, and a paragraph may run over twelve lines instead of six, because a text layer wraps at the page width. The reader's
label is now `modern-catalog-2`: what it reads changed, so proposals of `modern-catalog-1` are not rewritten (rule 5, D-609).

**D-729 Course sequence tables are not read, on purpose; this is a decision for the owner.** Both the department's page and the
handbook give every course's credits only in a sequence table ("Year 1 Fall", columns for number, name, day and credits). The
reader reads a row only under a required or choose heading (D-607, with a test named for a "sample plan of study"), and a
semester heading is neither. The handbook says its courses "must be completed in the semester and order presented", the
department's page does not. Reading the rows as required would be
the reader deciding what the program requires. So per-course credits are not proposed from public pages today, the rows are not
read for nothing either (nothing in them is wrong), and slash codes ("EDPS 6360/61", credits "2/1") and a day column between
the title and the credits remain unread. If the owner wants the handbook's sentence to open a plan section, that is a separate
spec: it needs the sentence, an "optional" exclusion ("Internship Summer (optional)") and a decision on a range per semester
("1-4"). Not done here because a guess would be a product decision.

**D-730 No `CatalogProfile` for the catalog's JSON API, and how the pages were fetched.** `catalog.utah.edu` is a Coursedog
catalog (Nuxt, server-rendered). Its program page shows the total credits and the names of the emphases in HTML, and the course
lists only as course ids inside the page's embedded data and in `app.coursedog.com/api/v1/cm/utah_peoplesoft/programs?...`, which
the page calls from the browser. A plain request to that endpoint answers 401 "Unauthenticated"; the page's own request carries
`Origin`, `Referer` and `X-Requested-With: catalog`. I did not repeat the request with those headers: that would be presenting
Lexvay as the university's own page. A profile is also not a clean addition for three reasons: the program's JSON holds ids, so
codes and credits need a second call (a search over all of the university's courses, `limit=50000`) and a join; a
`CatalogProfile` reads the stored pages of one document, and a document must be a PDF, DOCX or TXT upload (HTML only from an
export); and a rules array of `completedAllOf` with ids carries no credits, hours or groups. An adapter would need: the
university's permission or a documented public key for the API, a fetch step that stores one derived document (ids resolved to
code, title and credits), and a profile for that. The course pages (`/courses/<id>`) are server-rendered HTML and were read (D-728).
The pages were fetched with `curl`, a user agent that says what it is, three seconds or more between requests, after reading
`robots.txt` (department: only `/_analytics/` disallowed; catalog: `Allow: /`), and each was printed to PDF locally with
no further request, because an upload accepts no HTML. D-720 names Lexvay's own fetcher, which is built for registered rule
sources and cannot store a page as a program document; this deviation is reported to the owner.
The handbooks are on three hosts under paths that moved, one old URL redirecting to a broken address, and the 2025-26 PDF
reads fine through PDFBox with no OCR (43 pages, about 93 000 characters); see the report's section on the handbooks.
