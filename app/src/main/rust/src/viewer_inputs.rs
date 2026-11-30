//! Tells documents how the reader shows them through `sys.inputs`, as the format specification
//! says. All inputs are strings, as `typst compile --input` would pass them:
//! - `ebook-page-width`: the width of every page, e.g. `"300pt"`; one page's, even in the
//!   two-page layout
//! - `ebook-page-height`: the height of every page, e.g. `"420pt"`
//! - `ebook-base-font-size`: the size of body text, 7pt to 14pt, e.g. `"10pt"`
//! - `ebook-color-mode`: `"full-color"` or `"grayscale"`
//! - `ebook-layout`: `"one-page"` or `"two-page"`
//! - `ebook-skip-optional-ornaments`: `"true"` or `"false"`
//!
//! Every page must be exactly the size given; the reader refuses a document whose pages aren't.
//! Margins are the document's own choice, made from the page's dimensions. For example:
//! ```typ
//! #let width = eval(sys.inputs.at("ebook-page-width"))
//! #let height = eval(sys.inputs.at("ebook-page-height"))
//! // At least 12pt, and wide enough to keep lines within 12.5 cm.
//! #set page(width: width, height: height, margin: calc.max(12pt, (width - 12.5cm) / 2))
//! #set text(size: eval(sys.inputs.at("ebook-base-font-size")))
//! ```

use typst::foundations::{Dict, Str, Value};
use typst::{Library, LibraryExt};

/// What the document is told about how it's shown. Lengths are in points, `f32` as received
/// from Kotlin, so the inputs print as e.g. `"0.1pt"` rather than the widened
/// `"0.10000000149011612pt"`.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ViewerInputs {
    pub width: f32,
    pub height: f32,
    pub base_font_size: f32,
    pub grayscale: bool,
    pub two_page: bool,
    pub skip_optional_ornaments: bool,
}

/// The smallest and largest `ebook-base-font-size` the specification allows, in points.
pub const BASE_FONT_SIZES: std::ops::RangeInclusive<f32> = 7.0..=14.0;

/// The standard library with `sys.inputs` describing `inputs`.
pub fn library(inputs: ViewerInputs) -> Library {
    let mut dict = Dict::new();
    dict.insert("ebook-page-width".into(), length(inputs.width));
    dict.insert("ebook-page-height".into(), length(inputs.height));
    dict.insert("ebook-base-font-size".into(), length(inputs.base_font_size));
    dict.insert("ebook-color-mode".into(), string(if inputs.grayscale { "grayscale" } else { "full-color" }));
    dict.insert("ebook-layout".into(), string(if inputs.two_page { "two-page" } else { "one-page" }));
    dict.insert(
        "ebook-skip-optional-ornaments".into(),
        string(if inputs.skip_optional_ornaments { "true" } else { "false" }),
    );
    Library::builder().with_inputs(dict).build()
}

fn length(pt: f32) -> Value {
    Value::Str(Str::from(format!("{pt}pt")))
}

fn string(text: &str) -> Value {
    Value::Str(Str::from(text))
}
