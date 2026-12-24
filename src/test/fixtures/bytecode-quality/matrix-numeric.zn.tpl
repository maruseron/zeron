import zeron.numeric.Numeric;
import zeron.io.println;

fn add<T: Numeric<T> admits mutable>(left: T, right: T): T = left + right;
fn multiply<T: Numeric<T> admits mutable>(left: T, right: T): T = left * right;

fn compute(): {{T}} {
    let left: {{T}} = {{A}};
    let right: {{T}} = {{B}};
    return multiply(add(left, right), right);
}

fn main() {
    println("" + compute());
}
