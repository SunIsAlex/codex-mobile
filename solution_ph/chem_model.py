"""Exact and approximate aqueous equilibrium solvers for solution_ph."""

import math

Kw = 1e-14


def bisect_log_h(fn, lo_ph=0.0, hi_ph=14.0, iters=90):
    """Find unique root h = 10^(-pH) where fn(h) changes sign on [lo_ph, hi_ph]."""
    flo = fn(10.0 ** (-lo_ph))
    fhi = fn(10.0 ** (-hi_ph))
    if flo * fhi > 0:
        raise ValueError(f"Root not bracketed: f({lo_ph})={flo}, f({hi_ph})={fhi}")
    a, b = lo_ph, hi_ph
    for _ in range(iters):
        m = 0.5 * (a + b)
        fm = fn(10.0 ** (-m))
        if fm == 0.0:
            a = b = m
            break
        if fm * flo <= 0:
            b = m
        else:
            a = m
            flo = fm
    return 10.0 ** (-0.5 * (a + b))


def ph_of(h):
    return -math.log10(h)


# 1. Strong acid HCl
def exact_strong_acid(c):
    return 0.5 * (c + math.sqrt(c * c + 4.0 * Kw))


# 2. Monoprotic weak acid HA
def exact_weak_acid(c, Ka):
    return bisect_log_h(lambda h: h - c * Ka / (h + Ka) - Kw / h, -1.0, 14.0)


def quad_weak_acid(c, Ka):
    return 0.5 * (-Ka + math.sqrt(Ka * Ka + 4.0 * c * Ka))


def water_weak_acid(c, Ka):
    return math.sqrt(c * Ka + Kw)


def simple_weak_acid(c, Ka):
    return math.sqrt(c * Ka)


# 3. Monoprotic weak base B (returns [OH-])
def exact_weak_base_oh(c, Kb):
    return bisect_log_h(lambda oh: oh - c * Kb / (oh + Kb) - Kw / oh, -1.0, 14.0)


def exact_weak_base_h(c, Kb):
    return Kw / exact_weak_base_oh(c, Kb)


# 4. Buffer HA (ca) + NaA (cb)
def exact_buffer(ca, cb, Ka):
    return bisect_log_h(lambda h: cb + h - (ca + cb) * Ka / (h + Ka) - Kw / h, -1.0, 14.5)


def hh_buffer(ca, cb, Ka):
    return Ka * ca / cb


# 5. Diprotic weak acid H2A
def dist_diprotic(h, Ka1, Ka2):
    d = h * h + Ka1 * h + Ka1 * Ka2
    return (h * h / d, Ka1 * h / d, Ka1 * Ka2 / d)


def exact_diprotic(c, Ka1, Ka2):
    return bisect_log_h(
        lambda h: h - c * (Ka1 * h + 2.0 * Ka1 * Ka2) / (h * h + Ka1 * h + Ka1 * Ka2) - Kw / h,
        -1.0,
        14.0,
    )


# 6. Ampholyte NaHA
def exact_ampholyte(c, Ka1, Ka2):
    def fn(h):
        d = h * h + Ka1 * h + Ka1 * Ka2
        return h + c * h * h / d - c * Ka1 * Ka2 / d - Kw / h
    return bisect_log_h(fn, -0.5, 14.5)


def approx_ampholyte_step1(c, Ka1, Ka2):
    return math.sqrt(Ka1 * (Ka2 * c + Kw) / (Ka1 + c))


def approx_ampholyte_step2(c, Ka1, Ka2):
    return math.sqrt(Ka1 * Ka2 * c / (Ka1 + c))


def approx_ampholyte_step3(Ka1, Ka2):
    return math.sqrt(Ka1 * Ka2)


# 7. Weak acid + weak base salt NH4A (double hydrolysis)
def exact_double_hydrolysis(c, Ka, Kb):
    def fn(h):
        return c * h / (h + Kw / Kb) + h - c * Ka / (h + Ka) - Kw / h
    return bisect_log_h(fn, -0.5, 14.5)


def simple_double_hydrolysis(Ka, Kb):
    return math.sqrt(Ka * Kw / Kb)
