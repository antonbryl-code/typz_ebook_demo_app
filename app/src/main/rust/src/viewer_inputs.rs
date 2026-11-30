//! Tells documents the viewer's page geometry through `sys.inputs`.
//!
//! The viewer never changes a document's page setup itself. Documents that support reflowing
//! read these inputs (all strings in Typst length syntax, as `typst compile --input` would pass
//! them) and lay out their pages to fit the view; documents that ignore them render as authored:
//! - `ebook-page-width`: the width of a page, e.g. `"300pt"`
//! - `ebook-page-height`: the height of a page, e.g. `"420pt"`
//!
//! Margins are the document's own choice, made from the page's dimensions. For example:
//! ```typ
//! #let conf(doc, paper: "a4", margin: 2.5cm) = {
//!   let width = sys.inputs.at("ebook-page-width", default: none)
//!   if width == none {
//!     set page(paper: paper, margin: margin)
//!     doc
//!   } else {
//!     let width = eval(width)
//!     let height = eval(sys.inputs.at("ebook-page-height"))
//!     // At least 12pt, and wide enough to keep lines within 12.5 cm.
//!     set page(width: width, height: height, margin: calc.max(12pt, (width - 12.5cm) / 2))
//!     doc
//!   }
//! }
//! #show: conf
//! ```

use typst::foundations::{Dict, Str, Value};
use typst::{Library, LibraryExt};

/// Page geometry offered to the document, in points. `f32` as received from Kotlin, so the
/// inputs print as e.g. `"0.1pt"` rather than the widened `"0.10000000149011612pt"`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ViewerGeometry {
    pub width: f32,
    pub height: f32,
}

/// The standard library with `sys.inputs` describing `geometry`.
pub fn library(geometry: ViewerGeometry) -> Library {
    let mut inputs = Dict::new();
    inputs.insert("ebook-page-width".into(), length(geometry.width));
    inputs.insert("ebook-page-height".into(), length(geometry.height));
    Library::builder().with_inputs(inputs).build()
}

fn length(pt: f32) -> Value {
    Value::Str(Str::from(format!("{pt}pt")))
}
