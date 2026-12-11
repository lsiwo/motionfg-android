"""Pure-Python geometry checks for bounded MFG1 provider inputs."""
from numbers import Real

MAX_ROWS = 4096
FEATURES = 12


def _numpy_array(value):
    cls = type(value)
    return cls.__name__ == "ndarray" and cls.__module__.split(".", 1)[0] == "numpy"


def _array_contract(value, shape):
    if not _numpy_array(value):
        return False
    actual = getattr(value, "shape", None)
    dtype = getattr(value, "dtype", None)
    kind = getattr(dtype, "kind", None)
    return type(actual) is tuple and actual == shape and type(kind) is str and kind in "biuf"


def _scalar(value):
    if isinstance(value, Real):
        return True
    cls = type(value)
    return cls.__module__.split(".", 1)[0] == "numpy" and cls.__name__ == "bool_"


def _vector(value, size):
    if _array_contract(value, (size,)):
        return True
    return (type(value) in (list, tuple) and len(value) == size
            and all(_scalar(item) for item in value))


def validate_input_geometry(features, priors, limit):
    """Reject unsupported/oversized containers before provider materializes arrays."""
    if type(limit) is not int or limit < 1:
        raise ValueError("invalid row limit")
    if _numpy_array(priors):
        shape = getattr(priors, "shape", None)
        dtype = getattr(priors, "dtype", None)
        kind = getattr(dtype, "kind", None)
        if type(shape) is not tuple or len(shape) != 1 or type(kind) is not str or kind not in "biuf":
            raise ValueError("invalid priors geometry")
        rows = shape[0]
    elif type(priors) in (list, tuple):
        rows = len(priors)
        if not all(_scalar(value) for value in priors):
            raise ValueError("invalid priors values")
    else:
        raise ValueError("invalid priors container")

    if type(rows) is not int or not 1 <= rows <= min(limit, MAX_ROWS):
        raise ValueError("invalid priors geometry")

    if _numpy_array(features):
        if not _array_contract(features, (rows, FEATURES)):
            raise ValueError("invalid feature geometry")
    elif type(features) in (list, tuple):
        if len(features) != rows or not all(_vector(row, FEATURES) for row in features):
            raise ValueError("invalid feature geometry")
    else:
        raise ValueError("invalid feature container")
    return rows
