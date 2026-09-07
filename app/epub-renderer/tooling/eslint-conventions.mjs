const explicitMemberAccessibility = {
  meta: {
    type: 'suggestion',
    schema: [],
    messages: {
      explicit:
        'Declare public, protected, or private explicitly on this class member.',
    },
  },
  create(context) {
    const checkMember = (node) => {
      if (!node.accessibility && node.key?.type !== 'PrivateIdentifier') {
        context.report({ node, messageId: 'explicit' });
      }
    };
    return {
      MethodDefinition: checkMember,
      PropertyDefinition: checkMember,
      TSParameterProperty: checkMember,
    };
  },
};

const constLocalFunctions = {
  meta: {
    type: 'suggestion',
    schema: [],
    messages: {
      declaration:
        'Define nested functions with const; document any required exception with an ESLint disable comment.',
      binding: 'Bind local function expressions with const, not let or var.',
    },
  },
  create(context) {
    return {
      FunctionDeclaration(node) {
        const parent = node.parent;
        if (
          parent.type !== 'Program' &&
          parent.type !== 'ExportNamedDeclaration' &&
          parent.type !== 'ExportDefaultDeclaration'
        ) {
          context.report({ node, messageId: 'declaration' });
        }
      },
      VariableDeclarator(node) {
        if (
          node.parent.kind !== 'const' &&
          ['ArrowFunctionExpression', 'FunctionExpression'].includes(
            node.init?.type,
          )
        ) {
          context.report({ node, messageId: 'binding' });
        }
      },
      AssignmentExpression(node) {
        if (
          node.left.type === 'Identifier' &&
          ['ArrowFunctionExpression', 'FunctionExpression'].includes(
            node.right.type,
          )
        ) {
          context.report({ node, messageId: 'binding' });
        }
      },
    };
  },
};

const typeImportsFirst = {
  meta: {
    type: 'suggestion',
    fixable: 'code',
    schema: [],
    messages: {
      separate:
        'Use a separate import type declaration instead of inline type specifiers.',
      first:
        'Place import type declarations before value imports and executable statements.',
    },
  },
  create(context) {
    const source = context.sourceCode;
    return {
      ImportDeclaration(node) {
        if (node.importKind === 'type') {
          const preceding = node.parent.body.slice(
            0,
            node.parent.body.indexOf(node),
          );
          const firstValue = preceding.find(
            (statement) =>
              statement.type !== 'ImportDeclaration' ||
              statement.importKind !== 'type',
          );
          if (firstValue) {
            // Moving a declaration with comments may detach its explanation.
            // Leave ordering to the author rather than silently moving comments.
            context.report({ node, messageId: 'first' });
          }
          return;
        }

        const types = node.specifiers.filter(
          (specifier) => specifier.importKind === 'type',
        );
        if (types.length === 0) return;
        context.report({
          node,
          messageId: 'separate',
          fix(fixer) {
            if (source.getCommentsInside(node).length > 0) return null;
            const names = types.map((specifier) =>
              specifier.imported.name === specifier.local.name
                ? source.getText(specifier.imported)
                : source.getText(specifier.imported) +
                  ' as ' +
                  specifier.local.name,
            );
            const typeImport =
              'import type { ' +
              names.join(', ') +
              ' } from ' +
              source.getText(node.source) +
              ';';
            const values = node.specifiers.filter(
              (specifier) => specifier.importKind !== 'type',
            );
            if (values.length === 0) return fixer.replaceText(node, typeImport);
            const defaultImport = values.find(
              (specifier) => specifier.type === 'ImportDefaultSpecifier',
            );
            const named = values.filter(
              (specifier) => specifier.type === 'ImportSpecifier',
            );
            const parts = [];
            if (defaultImport) parts.push(source.getText(defaultImport));
            if (named.length)
              parts.push(
                '{ ' +
                  named
                    .map((specifier) => source.getText(specifier))
                    .join(', ') +
                  ' }',
              );
            const valueImport =
              'import ' +
              parts.join(', ') +
              ' from ' +
              source.getText(node.source) +
              ';';
            return fixer.replaceText(node, typeImport + '\n' + valueImport);
          },
        });
      },
    };
  },
};

export default {
  rules: {
    'explicit-member-accessibility': explicitMemberAccessibility,
    'const-local-functions': constLocalFunctions,
    'type-imports-first': typeImportsFirst,
  },
};
