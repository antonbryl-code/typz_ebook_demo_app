//! The `typst.toml` manifest at the root of a .typz file, which names the file to compile and
//! has a `[tool.typz-ebook]` section, required even if empty, with optional settings:
//!
//! ```toml
//! [project]
//! entrypoint = "main.typ"
//!
//! [tool.typz-ebook]
//! cover-image = "images/cover.png"
//! required-fonts = ["Inter", "Noto Serif"]
//! binding = "left"
//! ```
//!
//! A setting that's absent gets its default; one that's present but invalid is an error.

use toml::{Table, Value};
use typst::syntax::VirtualPath;

/// The `entrypoint` of the manifest's `[project]` section, as written there (a path relative
/// to the root of the .typz file).
pub fn entrypoint(manifest: &[u8]) -> Result<String, String> {
    let table = parse(manifest)?;
    let project = match table.get("project") {
        Some(Value::Table(project)) => project,
        Some(_) => return Err("project in typst.toml is not a section".into()),
        None => return Err("No [project] section in typst.toml".into()),
    };
    match project.get("entrypoint") {
        Some(Value::String(path)) if !path.trim().is_empty() => Ok(path.clone()),
        Some(Value::String(_)) => Err("The entrypoint in typst.toml is empty".into()),
        Some(_) => Err("The entrypoint in typst.toml is not a string".into()),
        None => Err("No entrypoint in the [project] section of typst.toml".into()),
    }
}

/// The name of the manifest's own section, under `[tool]`.
const SECTION: &str = "typz-ebook";

/// Which edge of the book its pages are bound at; `Right` is meant for right-to-left scripts.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Binding {
    Left,
    Right,
}

impl Binding {
    pub fn name(self) -> &'static str {
        match self {
            Binding::Left => "left",
            Binding::Right => "right",
        }
    }
}

/// Checks that the manifest has a `[tool.typz-ebook]` section, which every .typz file must have,
/// and that each of its settings that's present is valid.
pub fn check(manifest: &[u8]) -> Result<(), String> {
    let table = parse(manifest)?;
    let section = section(&table)?;
    cover_image_in(section)?;
    required_fonts_in(section)?;
    binding_in(section)?;
    Ok(())
}

/// The `cover-image` of the manifest's `[tool.typz-ebook]` section, as a normalized path from
/// the root of the .typz file; None if there is none. An error if it isn't a path inside the
/// .typz file.
pub fn cover_image(manifest: &[u8]) -> Result<Option<String>, String> {
    cover_image_in(section(&parse(manifest)?)?)
}

/// The `required-fonts` of the manifest's `[tool.typz-ebook]` section: font family names, as
/// written there (and so as Google Fonts spells them), without repeats; empty if there are none.
/// An error if it isn't a list of non-blank strings.
pub fn required_fonts(manifest: &[u8]) -> Result<Vec<String>, String> {
    required_fonts_in(section(&parse(manifest)?)?)
}

/// The `binding` of the manifest's `[tool.typz-ebook]` section, `Left` if there is none. An
/// error if it's neither "left" nor "right".
pub fn binding(manifest: &[u8]) -> Result<Binding, String> {
    binding_in(section(&parse(manifest)?)?)
}

fn section(table: &Table) -> Result<&Table, String> {
    match table.get("tool").and_then(Value::as_table).and_then(|tool| tool.get(SECTION)) {
        Some(Value::Table(section)) => Ok(section),
        Some(_) => Err(format!("tool.{SECTION} in typst.toml is not a section")),
        None => Err(format!("No [tool.{SECTION}] section in typst.toml")),
    }
}

fn cover_image_in(section: &Table) -> Result<Option<String>, String> {
    let invalid = || "cover-image in typst.toml is not a path to a file inside the .typz file".to_owned();
    match section.get("cover-image") {
        None => Ok(None),
        Some(Value::String(path)) => {
            let path = VirtualPath::new(path).map_err(|_| invalid())?;
            let path = path.get_without_slash();
            if path.is_empty() { Err(invalid()) } else { Ok(Some(path.to_owned())) }
        }
        Some(_) => Err("cover-image in typst.toml is not a string".into()),
    }
}

fn required_fonts_in(section: &Table) -> Result<Vec<String>, String> {
    let values = match section.get("required-fonts") {
        None => return Ok(Vec::new()),
        Some(Value::Array(values)) => values,
        Some(_) => return Err("required-fonts in typst.toml is not a list".into()),
    };
    let mut fonts: Vec<String> = Vec::new();
    for value in values {
        let name = match value.as_str().map(str::trim) {
            Some(name) if !name.is_empty() => name,
            Some(_) => return Err("required-fonts in typst.toml has a blank font name".into()),
            None => return Err(format!("required-fonts in typst.toml has {value}, not a font name")),
        };
        if !fonts.iter().any(|font| font == name) {
            fonts.push(name.to_owned());
        }
    }
    Ok(fonts)
}

fn binding_in(section: &Table) -> Result<Binding, String> {
    match section.get("binding") {
        None => Ok(Binding::Left),
        Some(Value::String(value)) if value == "left" => Ok(Binding::Left),
        Some(Value::String(value)) if value == "right" => Ok(Binding::Right),
        Some(value) => Err(format!("binding in typst.toml must be \"left\" or \"right\", not {value}")),
    }
}

fn parse(manifest: &[u8]) -> Result<Table, String> {
    let text = std::str::from_utf8(manifest).map_err(|_| "typst.toml is not valid UTF-8".to_owned())?;
    text.parse().map_err(|e| format!("Malformed typst.toml: {e}"))
}

#[cfg(test)]
mod tests {
    use super::{binding, check, cover_image, entrypoint, required_fonts, Binding};

    #[test]
    fn reads_project_entrypoint() {
        let manifest = "# A book\n[project]\nname = \"sample\"\nentrypoint = 'src/main.typ' # here\n";
        assert_eq!(entrypoint(manifest.as_bytes()), Ok("src/main.typ".into()));
    }

    #[test]
    fn accepts_other_spellings_of_the_same_table() {
        assert_eq!(entrypoint(b"project.entrypoint = \"a.typ\""), Ok("a.typ".into()));
        assert_eq!(entrypoint(b"project = { entrypoint = \"b.typ\" }"), Ok("b.typ".into()));
    }

    #[test]
    fn ignores_entrypoints_of_other_sections() {
        assert!(entrypoint(b"[package]\nentrypoint = \"lib.typ\"").is_err());
        assert!(entrypoint(b"entrypoint = \"main.typ\"\n[project]\n").is_err());
    }

    #[test]
    fn rejects_malformed_manifests() {
        assert!(entrypoint(b"[project\nentrypoint = \"main.typ\"").is_err());
        assert!(entrypoint(b"[project]\nentrypoint = 3").is_err());
        assert!(entrypoint(b"[project]\nentrypoint = \"  \"").is_err());
        assert!(entrypoint(b"project = 1").is_err());
        assert!(entrypoint(b"\xff").is_err());
        assert!(check(b"[tool\n").is_err());
    }

    #[test]
    fn accepts_the_section_even_if_empty() {
        assert_eq!(check(b"[tool.typz-ebook]"), Ok(()));
        assert_eq!(check(b"tool.typz-ebook = {}"), Ok(()));
        let full = b"[project]\nentrypoint = \"a.typ\"\n[tool.typz-ebook]\ncover-image = \"c.png\"\nrequired-fonts = [\"Inter\"]\nbinding = \"right\"";
        assert_eq!(check(full), Ok(()));
    }

    #[test]
    fn requires_the_section() {
        let missing = Err("No [tool.typz-ebook] section in typst.toml".to_owned());
        assert_eq!(check(b"[project]\nentrypoint = \"a.typ\""), missing);
        assert_eq!(check(b"[tool.typzy-reader]\ncover-image = \"c.png\""), missing);
        assert_eq!(check(b"tool = 1"), missing);
        assert!(check(b"[tool]\ntypz-ebook = 1").is_err());
        assert_eq!(binding(b"[project]\nentrypoint = \"a.typ\""), Err("No [tool.typz-ebook] section in typst.toml".to_owned()));
    }

    #[test]
    fn rejects_invalid_settings() {
        for manifest in [
            "cover-image = 3",
            "cover-image = \"\"",
            "cover-image = \"../c.png\"",
            "required-fonts = \"Inter\"",
            "required-fonts = [\"Inter\", 3]",
            "required-fonts = [\" \"]",
            "binding = \"Left\"",
            "binding = \"top\"",
            "binding = 1",
        ] {
            assert!(check(format!("[tool.typz-ebook]\n{manifest}").as_bytes()).is_err(), "{manifest}");
        }
    }

    #[test]
    fn reads_required_fonts() {
        let manifest = b"[tool.typz-ebook]\nrequired-fonts = [\"Inter\", \" Noto Serif \", \"Inter\"]";
        assert_eq!(required_fonts(manifest), Ok(vec!["Inter".to_owned(), "Noto Serif".to_owned()]));
        assert_eq!(required_fonts(b"[tool.typz-ebook]"), Ok(vec![]));
        assert_eq!(required_fonts(b"[tool.typz-ebook]\nrequired-fonts = []"), Ok(vec![]));
        assert!(required_fonts(b"[tool.typz-ebook]\nrequired-fonts = [3]").is_err());
    }

    #[test]
    fn normalizes_cover_image() {
        assert_eq!(cover_image(b"[tool.typz-ebook]\ncover-image = \"images/c.png\""), Ok(Some("images/c.png".into())));
        assert_eq!(cover_image(b"[tool.typz-ebook]\ncover-image = \"./images/../c.png\""), Ok(Some("c.png".into())));
        assert_eq!(cover_image(b"[tool.typz-ebook]"), Ok(None));
        assert!(cover_image(b"[tool.typz-ebook]\ncover-image = \"../c.png\"").is_err());
        assert!(cover_image(b"[tool\n").is_err());
    }

    #[test]
    fn reads_binding() {
        assert_eq!(binding(b"[tool.typz-ebook]"), Ok(Binding::Left));
        assert_eq!(binding(b"[tool.typz-ebook]\nbinding = \"left\""), Ok(Binding::Left));
        assert_eq!(binding(b"[tool.typz-ebook]\nbinding = \"right\""), Ok(Binding::Right));
        assert_eq!(
            binding(b"[tool.typz-ebook]\nbinding = \"top\""),
            Err("binding in typst.toml must be \"left\" or \"right\", not \"top\"".to_owned()),
        );
    }
}
