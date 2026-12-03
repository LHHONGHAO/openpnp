# OpenPnP Modern UI Integration — Phase 2

## Audited OpenPnP interfaces
- `Machine`: axes, heads, cameras, drivers, enabled/homed/busy state.
- `Axis`: ID, name and axis type.
- `Head`: nozzle collection and camera/head topology.
- `Camera`: capture, image dimensions and looking direction.
- `Driver`: controller identity and low-level driver methods.
- `Movable` / `HeadMountable`: movement and reachability APIs. The read-only adapter does not invoke them.

## Local API
The adapter binds to the loopback interface on port 4174:
- `GET /api/v1/status`: machine state, axes, heads and drivers.
- `GET /api/v1/cameras`: camera inventory.
- `GET /api/v1/cameras/{id}/frame.jpg`: one captured JPEG frame.

Only GET and OPTIONS are supported. Cross-origin requests are restricted to the local Vite origin. Responses are non-cacheable and set `X-Content-Type-Options: nosniff`.

## Safety boundary
No endpoint enables/disables the machine, homes it, moves an axis, actuates an output, or writes machine configuration. Motion commands require a separately reviewed contract, server-side state validation, reachability, soft-limit and safe-Z checks, request bounds, serialized execution, and simulated-driver tests.

## Configuration model
The seven-stage wizard is a workflow, not a replacement for OpenPnP machine XML. A machine-structure draft must be validated and mapped to supported OpenPnP objects before application. This phase does not mutate machine XML.

## Remaining work
- Start/stop lifecycle integration and packaged UI asset serving.
- Safe motion command API and simulated-driver safety tests.
- Editable schemas for all seven stages and XML round-trip validation.
- Browser and visual regression test suite.
