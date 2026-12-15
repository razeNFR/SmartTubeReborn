// Keeps the compiled TCL n-function between calls (the V8 runtime stays alive),
// so the preprocessed player is compiled once per player version instead of once per video.
var __tclN = null;

function __tclError(error) {
  return { type: "error", error: error instanceof Error ? `${error.message}\n${error.stack}` : `${error}` };
}

function __tclSolveWith(nFunction, challenges) {
  try {
    const results = {};
    for (const challenge of challenges) {
      results[challenge] = nFunction(challenge);
    }
    return { type: "result", results: results };
  } catch (error) {
    return __tclError(error);
  }
}

// Compiles the preprocessed player, solves the challenges and keeps the function on success
function __tclLoad(preprocessedPlayer, challenges) {
  try {
    const nFunction = new Function(preprocessedPlayer)();
    const output = __tclSolveWith(nFunction, challenges);
    if (output.type !== "error") {
      __tclN = nFunction;
    }
    return output;
  } catch (error) {
    return __tclError(error);
  }
}

function __tclSolveLoaded(challenges) {
  if (!__tclN) {
    return { type: "error", error: "No loaded player" };
  }
  return __tclSolveWith(__tclN, challenges);
}
