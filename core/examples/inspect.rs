//! Pass a saved response on stdin to inspect it without starting a phone.
use std::io::{self, Read};
fn main() {
    let mut args = std::env::args().skip(1);
    let mut body = String::new();
    io::stdin().read_to_string(&mut body).unwrap();
    println!(
        "{}",
        vynl::run(
            &args.next().unwrap(),
            &args.next().unwrap_or_default(),
            &body
        )
    );
}
