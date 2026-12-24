import zeron.lang.Comparable;
import zeron.io.println;

fn below<T: Comparable<T> admits mutable>(left: T, right: T): Boolean = left < right;

fn compute(): Boolean {
    let left: {{T}} = {{A}};
    let right: {{T}} = {{B}};
    return below(left, right);
}

fn main() {
    println("" + compute());
}
